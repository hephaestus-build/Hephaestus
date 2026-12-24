package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorWorkspaceCleanup;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeapOrder;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Every mentor eraser locks its rows in one order: sources, requests, events, effects, messages, then places, each by
 * id (transactions.mdx § 6). Each race holds the lowest contended row in a member's erasure step, as the step's own
 * first lock would. It then starts a workspace purge or a Slack disconnect and waits until that waits on the step. Then
 * the step runs for real. Before the one order, the other side held a higher row by then, and one side ended with
 * 40P01. Now both finish and no row is left. Case 10 runs the erasure's own pass, because the step's account locks are
 * part of its race.
 */
class MentorEraserLockOrderIntegrationTest extends BaseIntegrationTest {
    private static final String DIGEST = "a".repeat(64);

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private SlackDataEraser slack;

    @Autowired
    private MentorWorkspaceCleanup cleanup;

    @Autowired
    private MentorReviewIntakePass intake;

    @Autowired
    private MentorAttempts attempts;

    @Autowired
    private MentorSourceRepository sources;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private ApplicationContext beans;

    /** Case 10 meets the purge in the first store that it visits, and the purge holds a request. */
    private PersonDataService personData;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private long person;
    private long workspace;
    private MentorReviewFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        person = fixture.account();
        workspace = fixture.workspace();
        personData =
                TestErasure.of(beans).only("mentor_request", "mentor_source").build();
    }

    /** Case 1: the review deletion's cascade reached the higher request first and waited on the lower one. */
    @Test
    void shouldFinishAPurgeAndAMembersErasureOverTwoSealedReviewRequests() {
        var reviews = reviewsInPurgeOrder();
        var ids = ascending(2);
        UUID lower = reviewRequest(ids.get(0), reviews.get(1), "PERSONAL", null);
        UUID higher = reviewRequest(ids.get(1), reviews.get(0), "PERSONAL", null);
        HeapOrder.store("mentor_request", List.of(higher, lower));

        race("mentor_request", List.of(lock("mentor_request", lower)), this::purge);

        assertGone("mentor_request", lower, higher);
    }

    /** Case 2: the purge took the Slack sources in one pass and every source in a second one. */
    @Test
    void shouldFinishAPurgeAndAMembersErasureWhenThePurgeMeetsTheSourcesTwice() {
        var ids = ascending(3);
        UUID otherSlack = source(ids.get(0), ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE), "SLACK");
        UUID app = source(ids.get(1), person, "APP");
        UUID personSlack = source(ids.get(2), person, "SLACK");
        HeapOrder.store("mentor_source", List.of(personSlack, app, otherSlack));

        race("mentor_source", List.of(lock("mentor_source", app)), this::purge);

        assertGone("mentor_source", otherSlack, app, personSlack);
    }

    /** Case 3a: a sealed review's event before its intake has no source and no request. */
    @Test
    void shouldFinishAPurgeAndAMembersErasureOverTwoPendingReviewEvents() {
        var reviews = reviewsInPurgeOrder();
        var ids = ascending(2);
        UUID lower = reviewEvent(ids.get(0), reviews.get(1));
        UUID higher = reviewEvent(ids.get(1), reviews.get(0));
        HeapOrder.store("mentor_event", List.of(higher, lower));

        race("mentor_event", List.of(lock("mentor_event", lower)), this::purge);

        assertGone("mentor_event", lower, higher);
    }

    /** Case 3b: a notice has no request. The purge's delete starts at the higher one, which the table stores first. */
    @Test
    void shouldFinishAPurgeAndAMembersErasureOverTwoNotices() {
        var ids = ascending(2);
        UUID lower = effect(ids.get(0), null, "RETENTION_NOTICE");
        UUID higher = effect(ids.get(1), null, "RETENTION_NOTICE");
        HeapOrder.store("mentor_effect", List.of(higher, lower));

        race("mentor_effect", List.of(lock("mentor_effect", lower)), this::purge);

        assertGone("mentor_effect", lower, higher);
    }

    /**
     * Case 4: a Slack disconnect deleted the Slack effects of a member's review requests without their requests, while
     * the erasure held the requests and then took the effects.
     */
    @Test
    void shouldFinishASlackDisconnectAndAMembersErasureOverTheSlackEffectsOfReviewRequests() {
        var reviews = List.of(
                fixture.sealed("MENTOR").review(), fixture.sealed("MENTOR").review());
        var requestIds = ascending(2);
        UUID first = reviewRequest(requestIds.get(0), reviews.get(0), "PERSONAL", null);
        UUID second = reviewRequest(requestIds.get(1), reviews.get(1), "PERSONAL", null);
        var effectIds = ascending(2);
        UUID lower = effect(effectIds.get(0), first, "ANSWER");
        UUID higher = effect(effectIds.get(1), second, "ANSWER");
        HeapOrder.store("mentor_effect", List.of(higher, lower));

        race(
                "mentor_effect",
                List.of(lock("mentor_request", first), lock("mentor_request", second), lock("mentor_effect", lower)),
                () -> slack.eraseWorkspace(workspace));

        assertGone("mentor_effect", lower, higher);
    }

    /** Case 5: a question and its answer. The request's deletion reached the answer first, the higher id. */
    @Test
    void shouldFinishAPurgeAndAMembersErasureOverAQuestionAndItsAnswer() {
        UUID request = messageRequest(source(UUID.randomUUID(), person, "APP"));
        UUID place = place();
        var ids = ascending(2);
        UUID question = message(ids.get(0), place, request, "QUESTION");
        UUID answer = message(ids.get(1), place, request, "ANSWER");
        HeapOrder.store("mentor_message", List.of(answer, question));

        race("mentor_message", List.of(lock("mentor_message", question)), this::purge);

        assertGone("mentor_message", question, answer);
    }

    /** Case 6: the mentor step deletes a sealed review's rows itself, so the review's deletion cascades into none. */
    @Test
    void shouldDeleteTheSealedReviewRowsOfEveryOwnerBeforeTheReviewsGo() {
        UUID team = UUID.randomUUID();
        owner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Team', now())",
                team,
                workspace);
        var reviews = List.of(
                fixture.sealed("MENTOR").review(), fixture.sealed("MENTOR").review());
        UUID personal = reviewRequest(UUID.randomUUID(), reviews.get(0), "PERSONAL", null);
        UUID teams = reviewRequest(UUID.randomUUID(), reviews.get(1), "TEAM", team);
        UUID event = reviewEvent(UUID.randomUUID(), fixture.sealed("MENTOR").review());

        transactions.executeWithoutResult(status -> cleanup.deleteWorkspaceData(workspace));

        assertGone("mentor_request", personal, teams);
        assertGone("mentor_event", event);
        for (UUID review : reviews) {
            assertThat(owner.queryForObject("SELECT count(*) FROM review WHERE id = ?", Integer.class, review))
                    .as("review %s", review)
                    .isOne();
        }
    }

    /**
     * Case 7: the helper runs as its caller. The chart lets the app execute it, but row security then limits it to the
     * bound owner's rows, which the app may already lock: its passes need only the table rights that the app holds. A
     * source and a sealed review's request, which has no source, stand for the helper's two kinds of predicate.
     */
    @Test
    void shouldLockOnlyTheBoundOwnersRowsWhenTheAppCallsTheLockHelper() {
        long other = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var reviews = List.of(
                fixture.sealed("MENTOR").review(), fixture.sealed("MENTOR").review());
        var own = List.of(
                new Row("mentor_source", source(UUID.randomUUID(), person, "APP")),
                new Row("mentor_request", reviewRequest(UUID.randomUUID(), reviews.get(0), "PERSONAL", null)));
        var foreign = List.of(
                new Row("mentor_source", source(UUID.randomUUID(), other, "APP")),
                new Row("mentor_request", reviewRequestOf(other, reviews.get(1))));

        assertThat(owner.queryForObject("""
                        SELECT NOT p.prosecdef
                            AND has_function_privilege('hephaestus_app', p.oid, 'EXECUTE')
                            AND (SELECT bool_and(has_table_privilege('hephaestus_app', 'public.' || t, 'SELECT')
                                    AND has_table_privilege('hephaestus_app', 'public.' || t, 'UPDATE'))
                                FROM unnest(ARRAY['mentor_source', 'mentor_request', 'mentor_event', 'mentor_effect',
                                    'mentor_message', 'mentor_place']) t)
                        FROM pg_proc p WHERE p.oid = 'public.mentor_lock_workspace_rows(bigint)'::regprocedure
                        """, Boolean.class)).isTrue();
        transactions.executeWithoutResult(status -> {
            owners.ofJob(person);
            jdbc.queryForList("SELECT public.mentor_lock_workspace_rows(?)", workspace);

            for (Row row : foreign) {
                assertThat(owner.queryForList(
                                "SELECT id FROM " + row.table() + " WHERE id = ? FOR UPDATE NOWAIT",
                                UUID.class,
                                row.id()))
                        .as("another owner's %s", row.table())
                        .containsExactly(row.id());
            }
            for (Row row : own) {
                assertThatThrownBy(() -> owner.queryForList(
                                "SELECT id FROM " + row.table() + " WHERE id = ? FOR UPDATE NOWAIT",
                                UUID.class,
                                row.id()))
                        .as("the bound owner's %s", row.table())
                        .isInstanceOf(DataAccessException.class)
                        .rootCause()
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                cause -> assertThat(cause.getSQLState()).isEqualTo("55P03"));
            }
        });
    }

    /**
     * Case 8: a purge holds the workspace before its first mentor lock pass. The review intake pass then skips the
     * workspace's event instead of opening a request that the purge's passes would meet out of order.
     */
    @Test
    void shouldLeaveASealedReviewToALaterPassWhileAPurgeHoldsTheWorkspace() {
        UUID event = reviewEvent(UUID.randomUUID(), fixture.sealed("MENTOR").review());

        int taken = Objects.requireNonNull(owner.execute((ConnectionCallback<Integer>) connection -> {
            connection.setAutoCommit(false);
            try (var hold = connection.prepareStatement("SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE")) {
                hold.setLong(1, workspace);
                hold.executeQuery().close();
                return admitted(10);
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }));

        assertThat(taken).isZero();
        assertThat(owner.queryForObject("SELECT disposition FROM mentor_event WHERE id = ?", String.class, event))
                .isEqualTo("PENDING");
        assertThat(owner.queryForObject("SELECT count(*) FROM mentor_request WHERE event_id = ?", Integer.class, event))
                .isZero();
    }

    /**
     * Case 9: intake skips only a workspace that another transaction holds. An event of a suspended workspace is taken
     * as before, so such events never fill the pass's batch and hold back the account's other events.
     */
    @Test
    void shouldTakeTheEventOfASuspendedWorkspaceThatNoPurgeHolds() {
        UUID event = reviewEvent(UUID.randomUUID(), fixture.sealed("MENTOR").review());
        owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);

        assertThat(admitted(10)).isOne();

        assertThat(owner.queryForObject("SELECT disposition FROM mentor_event WHERE id = ?", String.class, event))
                .isNotEqualTo("PENDING");
    }

    /**
     * Case 10: the administrator who authorized the erasure is a member of the workspace, or was one. The purge holds
     * the person's request and stops before it deletes the administrator's membership, which updates the
     * administrator's account. The step waits at the workspace row then. Before, it held that account and waited for
     * the request, and one side ended with 40P01.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFinishAPurgeAndAnErasureThatAMemberOfTheWorkspaceAuthorized(boolean leftTheWorkspace) throws Exception {
        // The preview of an erasure resolves the person's GitHub identity, which needs a numeric native id.
        owner.update(
                "UPDATE identity SET provider_user_key = ? WHERE account_id = ?",
                Long.toString(9_000_000_000L + person),
                person);
        UUID request = messageRequest(source(UUID.randomUUID(), person, "APP"));
        long administrator = administrator(leftTheWorkspace);
        UUID erasure = admitErasure(administrator);
        ErasureFixtures.pastTheOpenWrites(jdbc, erasure);
        var holderPid = new AtomicInteger();
        var membership = HeldTransaction.holdIn(transactions, jdbc, () -> {
            holderPid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
            jdbc.queryForList(
                    "SELECT account_id FROM membership WHERE workspace_id = ? AND account_id = ? FOR UPDATE",
                    workspace,
                    administrator);
        });
        var purge = CompletableFuture.runAsync(this::purge, Thread::startVirtualThread);
        Awaitility.await().atMost(Duration.ofSeconds(8)).until(() -> blocksAnother(holderPid.get()));
        assertThat(owner.queryForList("SELECT id FROM mentor_request WHERE id = ? FOR UPDATE SKIP LOCKED", request))
                .as("the purge holds the mentor request while it waits for the membership")
                .isEmpty();

        var erasing = CompletableFuture.runAsync(() -> personData.run(erasure), Thread::startVirtualThread);
        membership.commitAfter(
                erasing,
                () -> Awaitility.await()
                        .atMost(Duration.ofSeconds(8))
                        .until(() -> blocksBehindAnother(holderPid.get())));

        assertThat(purge).succeedsWithin(Duration.ofSeconds(30));
        assertThat(erasing).succeedsWithin(Duration.ofSeconds(30));
        var ended = personData.get(erasure).request();
        assertThat(ended.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(ended.getFailureCode()).isNull();
        assertGone("mentor_request", request);
    }

    /**
     * Case 11: the purge holds the request and waits to delete the membership. Before the workspace hold, the
     * attempt shared the account and waited for the purge's request or review. Releasing the membership let its
     * deletion wait for the account in turn (40P01). Now the purge finishes and the attempt loses its lease.
     */
    @ParameterizedTest
    @EnumSource(
            value = WorkClass.class,
            names = {"INTERACTIVE", "BACKGROUND"})
    void shouldLoseTheCommitWhenAPurgeHoldsItsRequest(WorkClass workClass) throws Exception {
        var lease = claim(workClass);
        Outcome outcome = workClass == WorkClass.INTERACTIVE
                ? new Outcome.Answered(new BasisRef(UUID.randomUUID()), "Use a guard clause.")
                : new Outcome.Reviewed(ReviewDecision.silent(ReviewOutcome.NOT_ENABLED));
        assertThat(duringPurge(lease, () -> attempts.commit(lease, outcome))).isEqualTo(new CommitResult.Lost());
    }

    @Test
    void shouldLosePrepareWhenAPurgeHoldsTheReviewRequest() throws Exception {
        var lease = claim(WorkClass.BACKGROUND);
        assertThat(duringPurge(lease, () -> attempts.prepare(lease))).isEqualTo(new PrepareResult.Lost());
    }

    @Test
    void shouldRefuseRenewalWhenAPurgeHoldsTheQuestion() throws Exception {
        var lease = claim(WorkClass.INTERACTIVE);
        assertThat(duringPurge(lease, () -> attempts.renew(lease, Duration.ofMinutes(2))))
                .isFalse();
    }

    @Test
    void shouldRefuseDispatchWhenAPurgeHoldsTheReviewRequest() throws Exception {
        var lease = claim(WorkClass.BACKGROUND);
        var route = FrozenRoute.workspace(workspace, ModelCatalog.WORKSPACE, 11L, 12L);
        boolean current = duringPurge(
                lease,
                () -> Objects.requireNonNull(transactions.execute(
                        status -> attempts.currentReview(person, lease.attemptId(), lease.leaseEpoch(), route))));
        assertThat(current).isFalse();
    }

    /** Case 12: a routine writer delays the result. A suspension stops it. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSaveTheReviewAfterAWorkspaceWriteUnlessItSuspendsTheWorkspace(boolean suspend) throws Exception {
        var lease = claim(WorkClass.BACKGROUND);
        var outcome = new Outcome.Reviewed(ReviewDecision.silent(ReviewOutcome.NOT_ENABLED));
        var commit = Objects.requireNonNull(transactions.execute(status -> {
            int holder = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT pg_backend_pid() FROM workspace WHERE id = ? FOR UPDATE", Integer.class, workspace));
            var waiting =
                    CompletableFuture.supplyAsync(() -> attempts.commit(lease, outcome), Thread::startVirtualThread);
            Awaitility.await().atMost(Duration.ofSeconds(8)).until(() -> blocksAnother(holder));
            if (suspend) jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);
            return waiting;
        }));

        assertThat(commit.get(30, TimeUnit.SECONDS))
                .isEqualTo(
                        suspend
                                ? new CommitResult.Lost()
                                : new CommitResult.Settled(
                                        MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    /** One intake pass. It does not wait for the copy fence, so the lease keeps the erasures of other tests out. */
    private int admitted(int limit) {
        try (var _ = copies.capture()) {
            return intake.admit(person, limit);
        }
    }

    private AttemptLease claim(WorkClass workClass) {
        if (workClass == WorkClass.INTERACTIVE) {
            UUID request = messageRequest(source(UUID.randomUUID(), person, "APP"));
            transactions.executeWithoutResult(status -> {
                owners.ofJob(person);
                assertThat(sources.insertOwner(person)).isOne();
                assertThat(sources.queueAttempt(UUID.randomUUID(), person, request, 600))
                        .isOne();
            });
        } else {
            fixture.event(fixture.sealed("MENTOR"), "now()");
            assertThat(admitted(1)).isOne();
        }
        return attempts.claim(person, workClass, 1, Duration.ofMinutes(2)).getFirst();
    }

    /**
     * Runs {@code action} while a purge holds the lease's request. The thread of the action holds the copy fence from
     * before the purge on: a commit waits for that fence without a limit, so an erasure of another test could keep it
     * from the purge's rows until the purge itself gave up its wait.
     */
    private <T> T duringPurge(AttemptLease lease, Supplier<T> action) throws Exception {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var admitted = new CompletableFuture<Void>();
            var purgeWaits = new CountDownLatch(1);
            var waiting = CompletableFuture.supplyAsync(
                    () -> {
                        try (var _ = copies.capture()) {
                            admitted.complete(null);
                            await(purgeWaits);
                            return action.get();
                        }
                    },
                    workers);
            CompletableFuture.anyOf(admitted, waiting).get();
            var both = Objects.requireNonNull(transactions.execute(status -> {
                int holder = Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT pg_backend_pid() FROM membership WHERE workspace_id = ? AND account_id = ? FOR UPDATE",
                        Integer.class,
                        workspace,
                        person));
                var purge = CompletableFuture.runAsync(this::purge, workers);
                Awaitility.await().atMost(Duration.ofSeconds(8)).until(() -> blocksAnother(holder));
                assertThat(owner.queryForList(
                                "SELECT id FROM mentor_request WHERE id = ? FOR UPDATE SKIP LOCKED", lease.requestId()))
                        .as("the purge holds the request before the attempt proceeds")
                        .isEmpty();
                purgeWaits.countDown();
                Awaitility.await().atMost(Duration.ofSeconds(8)).until(() -> blocksBehindAnother(holder));
                return purge.thenCombine(waiting, (ignored, result) -> result);
            }));
            T result = both.get(30, TimeUnit.SECONDS);
            assertGone("mentor_request", lease.requestId());
            assertGone("mentor_attempt", lease.attemptId());
            return result;
        }
    }

    private record Row(String table, UUID id) {}

    private long administrator(boolean leftTheWorkspace) {
        var administrator = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long id = Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        owner.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source, left_at)"
                        + " VALUES (?, ?, 'MEMBER', 'PERSON', CASE WHEN ? THEN now() END)",
                workspace,
                id,
                leftTheWorkspace);
        return id;
    }

    private UUID admitErasure(long administrator) {
        UUID id = personData.preview(administrator, person, List.of()).request().getId();
        personData.requestErasure(id, administrator, true, false);
        return id;
    }

    /**
     * The member's erasure step for {@code store} holds {@code prefix}, the step's own first locks. Then {@code other}
     * runs until it waits on the step, and then the step runs for real. Both must finish.
     */
    private void race(String store, List<Runnable> prefix, Runnable other) {
        var locked = new CountDownLatch(1);
        var go = new CountDownLatch(1);
        var pid = new AtomicInteger();
        var erasure = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> {
                    owners.ofJob(person);
                    prefix.forEach(Runnable::run);
                    pid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    locked.countDown();
                    await(go);
                    var contributor = store(store);
                    var scope = new PersonScope(person, List.of(), List.of());
                    contributor.erase(contributor.select(scope), scope);
                }),
                Thread::startVirtualThread);
        CompletableFuture<Void> running = CompletableFuture.completedFuture(null);
        try {
            await(locked);
            running = CompletableFuture.runAsync(other, Thread::startVirtualThread);
            Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> blocksAnother(pid.get()));
        } finally {
            go.countDown();
        }
        assertThat(erasure).succeedsWithin(Duration.ofSeconds(30));
        assertThat(running).succeedsWithin(Duration.ofSeconds(30));
    }

    private Runnable lock(String table, UUID id) {
        return () -> assertThat(
                        jdbc.queryForList("SELECT id FROM " + table + " WHERE id = ? FOR UPDATE", UUID.class, id))
                .as("the member's own %s", table)
                .containsExactly(id);
    }

    private void purge() {
        lifecycle.purgeWorkspace(workspaces.findById(workspace).orElseThrow().getWorkspaceSlug());
    }

    /**
     * Two sealed reviews, in the order in which the purge's review deletion reaches them. A rolled-back probe of the
     * same statement tells that order: a table that held rows before can store the second review in front of the first.
     * The probe is a condition of the statement. A trigger would hold the table that the other tests write.
     */
    private List<UUID> reviewsInPurgeOrder() {
        var first = fixture.sealed("MENTOR").review();
        var second = fixture.sealed("MENTOR").review();
        return firstReviewDeleted().equals(first) ? List.of(first, second) : List.of(second, first);
    }

    private UUID firstReviewDeleted() {
        return Objects.requireNonNull(owner.execute((ConnectionCallback<UUID>) connection -> {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("""
                        CREATE FUNCTION public.probe_first_review(id uuid) RETURNS boolean LANGUAGE plpgsql AS $$
                        BEGIN RAISE EXCEPTION 'first review %', id; END $$
                        """);
                try (var delete = connection.prepareStatement(
                        "DELETE FROM review WHERE workspace_id=? AND public.probe_first_review(id)")) {
                    delete.setLong(1, workspace);
                    delete.executeUpdate();
                }
                throw new IllegalStateException("The workspace has no review");
            } catch (SQLException probe) {
                String message = Objects.requireNonNullElse(probe.getMessage(), "");
                int at = message.indexOf("first review ");
                assertThat(at).as(message).isNotNegative();
                return UUID.fromString(message.substring(at + 13, at + 13 + 36));
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }));
    }

    /** {@code n} new ids in the order in which PostgreSQL sorts them. */
    private static List<UUID> ascending(int n) {
        return Stream.generate(UUID::randomUUID)
                .limit(n)
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
    }

    private UUID source(UUID id, long account, String transport) {
        owner.update("""
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind)
                VALUES (?, ?, ?, ?, 'D1', ?, 'MENTOR', '1700000000.000100', 'LIVE', ?, 'PERSONAL')
                """, id, account, transport.equals("SLACK") ? 7L : null, workspace, id.toString(), transport);
        return id;
    }

    private UUID messageRequest(UUID source) {
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation)
                VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'D1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'app-message:1', 0)
                """, request, person, source);
        return request;
    }

    private UUID reviewRequest(UUID id, UUID review, String ownerKind, @Nullable UUID team) {
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, team_id)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', ?, ?)
                """, id, team == null ? person : null, UUID.randomUUID(), review, workspace, ownerKind, team);
        return id;
    }

    /** A sealed review's request of another person, who has no account row: the request names no account key. */
    private UUID reviewRequestOf(long account, UUID review) {
        UUID id = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', 'PERSONAL')
                """, id, account, UUID.randomUUID(), review, workspace);
        return id;
    }

    private UUID reviewEvent(UUID id, UUID review) {
        owner.update("""
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at)
                VALUES (?, ?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now())
                """, id, person, workspace, review, UUID.randomUUID(), DIGEST);
        return id;
    }

    /** A Slack effect of the person: an answer to {@code request}, or a notice without one. */
    private UUID effect(UUID id, @Nullable UUID request, String kind) {
        owner.update(
                """
                INSERT INTO mentor_effect(id, account_id, owner_kind, workspace_id, request_id, request_version,
                    effect_key, kind, audience_transport, audience_container_id, transport, route_team_id,
                    route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, delivery_generation, created_at)
                VALUES (?, ?, 'PERSONAL', ?, ?, ?, ?, ?, 'SLACK', 'D1', 'SLACK', 'T1', 'D1', '1700000000.000100', 7, ?,
                    'U1', ?, 1, 1, 1, 'SLACK', now() + interval '1 hour', ?, now())
                """,
                id,
                person,
                workspace,
                request,
                request == null ? null : 1,
                id.toString(),
                kind,
                person,
                "f".repeat(64),
                request == null ? null : 0L);
        return id;
    }

    private UUID place() {
        UUID place = UUID.randomUUID();
        owner.update(
                "INSERT INTO mentor_place(id, account_id, kind, workspace_id, created_at) VALUES (?, ?, 'APP', ?, now())",
                place,
                person,
                workspace);
        return place;
    }

    private UUID message(UUID id, UUID place, UUID request, String kind) {
        owner.update("""
                INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, text, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'How do I split this change?', now())
                """, id, person, place, kind, id.toString(), request);
        return id;
    }

    private PersonDataContributor store(String name) {
        return catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(contributor -> contributor.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private void assertGone(String table, UUID... ids) {
        for (UUID id : ids) {
            assertThat(owner.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, id))
                    .as("%s %s", table, id)
                    .isZero();
        }
    }

    private boolean blocksAnother(int pid) {
        jdbc.execute("SELECT pg_stat_clear_snapshot()");
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                Boolean.class,
                pid));
    }

    /** Whether a session waits for a session that itself waits for {@code pid}. */
    private boolean blocksBehindAnother(int pid) {
        jdbc.execute("SELECT pg_stat_clear_snapshot()");
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM pg_stat_activity first JOIN pg_stat_activity second
                    ON first.pid = ANY(pg_blocking_pids(second.pid))
                    WHERE ? = ANY(pg_blocking_pids(first.pid)))
                """, Boolean.class, pid));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
