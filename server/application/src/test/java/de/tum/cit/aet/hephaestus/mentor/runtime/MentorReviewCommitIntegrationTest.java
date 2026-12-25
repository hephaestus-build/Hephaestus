package de.tum.cit.aet.hephaestus.mentor.runtime;

import static de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls.Session.PRACTICE_PAGE;
import static de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls.Session.WORK_PLACE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackOutcomes;
import de.tum.cit.aet.hephaestus.mentor.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorReviewCounts;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * A personal review request's prepare, dispatch fence and commit (RV3 § 3, rows V4, V5, V9 to V12, V19, V21, V26 and
 * V27, personal scope), the proxy's send fence, and the one writer of what an attempt read.
 */
class MentorReviewCommitIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(5);
    /** How long the answer may take: its listener runs after the commit, on its own thread. */
    private static final Duration ANSWER_WAIT = Duration.ofSeconds(30);

    private static final Outcome SILENT = new Outcome.Reviewed(ReviewDecision.silent(ReviewOutcome.NOT_ENABLED));

    @Autowired
    private MentorReviewIntakePass intake;

    @Autowired
    private MentorAttempts attempts;

    @Autowired
    private MentorAttemptBasisRecorder basis;

    @Autowired
    private MentorCallSources callSources;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private ReviewEndings endings;

    @Autowired
    private FeedbackOutcomes outcomes;

    @Autowired
    private ApplicationContext application;

    @Autowired
    private ExhaustedClaims exhausted;

    @Autowired
    private MentorReviewRepository reviewRows;

    @Autowired
    private MentorWorkPlaceRepository placeRows;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private ReviewKeyLock reviewKeys;

    @Autowired
    private ReviewAuthority authority;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private Removals removals;

    @Autowired
    private EntityManager entities;

    @Autowired
    private OnWorkFeedback onWork;

    @Autowired
    private MentorCallSourceRepository callSourceRows;

    @Autowired
    private WorkPlaceCompositions workPlaces;

    @Autowired
    private Clock clock;

    @Autowired
    private PracticePageCompositions pages;

    /** The application's own connections: a statement in a transaction runs on the connection of that transaction. */
    @Autowired
    private JdbcTemplate jdbc;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    /** This test's own counts: the reviews of other tests end in the server's registry. */
    private final MeterRegistry registry = new SimpleMeterRegistry();

    private MentorReviewFixture seeds;
    private FrozenRoute route;

    /** What the review assignment admits, and how often it was asked: no module implements the port yet. */
    private RouteAdmission admission;

    private int admissions;

    /** Whether the review still routes to the frozen route, and whether the team AI rule permits it, as the ports say. */
    private boolean routesNow;

    private boolean teamAiPermits;

    /** The runtime with the review kind on this test's route port; the server's own wiring denies every route. */
    private MentorAttempts reviews;

    /** The work places' runtime with the review kind on this test's route port. */
    private MentorWorkPlaceAttempts places;

    /** The send fence on this test's runtimes, whose route port admits the test's made-up model. */
    private MentorDispatchFence dispatch;

    /** The job that sealed the review of the last {@link #leased()} attempt. */
    private UUID sealedJob = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        OwnDoubles.useWith(application, outcomes, registry);
        newAuthor();
        admissions = 0;
        routesNow = true;
        teamAiPermits = true;
        reviews = runtime(rules(onWork));
        places = new MentorWorkPlaceAttempts(
                placeRows,
                workspaceLocks,
                copies,
                owners,
                reviewKeys,
                authority,
                rules(onWork),
                onWork,
                clock,
                exhausted,
                endings);
        dispatch = new MentorReviewDispatch(
                callSourceRows,
                reviews,
                places,
                reviewRows,
                workPlaces,
                pages,
                onWork,
                copies,
                new TransactionTemplate(transactions),
                clock,
                mock(MentorTeamAttempts.class));
    }

    /** The review kind on this test's route port and team AI rule, submitting through {@code feedback}. */
    private ReviewKindRules rules(OnWorkFeedback feedback) {
        ReviewRouteAdmission routes = new ReviewRouteAdmission() {
            @Override
            public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef review) {
                admissions++;
                return admission;
            }

            @Override
            public boolean routes(ReviewScope scope, SealedReviewRef review, FrozenRoute frozen) {
                return routesNow;
            }
        };
        return new ReviewKindRules(
                reviewRows,
                placeRows,
                authority,
                routes,
                feedback,
                (workspace, review) -> teamAiPermits,
                mock(TeamSealCommit.class),
                pages);
    }

    private MentorAttempts runtime(ReviewKindRules rules) {
        return new MentorAttempts(
                attemptRows,
                copies,
                workspaceLocks,
                removals,
                owners,
                mock(MentorAuthorization.class),
                mock(MentorSourceEvidence.class),
                List.of(rules),
                new MentorReviewSignals(new MentorReviewCounts(registry), reviewRows),
                exhausted,
                endings);
    }

    /**
     * V26, V27 (C2, C4): prepare freezes the admitted route. A crash after the model's answer leaves the lease to lapse;
     * the reclaim runs at epoch + 1 on the same route without a second admission, and its one commit answers the review
     * silently. V5: a commit under the lapsed lease's epoch and token writes nothing.
     */
    @Test
    void shouldKeepTheFrozenRouteForAReclaimAndCommitOnceWhenTheFirstHolderCrashed() {
        AttemptLease first = leased();
        assertThat(prepare(first)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        assertThat(attempt(first))
                .containsEntry("route_payer", "WORKSPACE")
                .containsEntry("route_workspace_id", seeds.workspace())
                .containsEntry("route_model_id", 11L)
                .containsEntry("route_connection_id", 12L);

        lapse(first);
        AttemptLease second = claim();
        assertThat(second.leaseEpoch()).isEqualTo(first.leaseEpoch() + 1);
        admission =
                new RouteAdmission.Admitted(FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 21L, 22L));
        assertThat(prepare(second)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        assertThat(admissions).isOne();
        assertThat(commit(first, SILENT)).as("the stale lease").isEqualTo(new CommitResult.Lost());
        assertThat(attempt(second)).containsEntry("state", "LEASED").containsEntry("lease_epoch", second.leaseEpoch());
        assertThat(request(second)).containsEntry("state", "RUNNING");

        assertThat(commit(second, SILENT))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(request(second))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("work_outcome", "NOT_ENABLED")
                .containsEntry("advice_outcome", "NOT_ENABLED")
                .containsEntry("contact_outcome", "NOT_ENABLED")
                .containsEntry("post_outcome", null);
        assertThat(attempt(second)).containsEntry("state", "ENDED").containsEntry("end_reason", "ANSWERED");
        assertThat(commit(second, SILENT)).as("a second commit").isEqualTo(new CommitResult.Lost());
    }

    /**
     * The seal can come before the review's job ends. While the review still runs, the claim takes no lease and spends
     * no claim: the attempt stays queued, out of the due listing, until one runner tick passed. Once the review ended,
     * the next claim takes it with its first claim and decides it.
     */
    @Test
    void shouldClaimNothingWhileTheSealedReviewRunsAndDecideItOnceTheReviewEnded() {
        var sealed = seeds.running("MENTOR");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        seeds.event(sealed, "now()");
        assertThat(withoutErasure(() -> intake.admit(seeds.account(), 20))).isOne();
        UUID waiting =
                UUID.fromString(String.valueOf(attemptOfReview(sealed.review()).get("id")));

        assertThat(claim(null)).isEmpty();
        assertThat(admissions).isZero();
        assertThat(attemptRow(waiting))
                .containsEntry("state", "QUEUED")
                .containsEntry("claims", 0)
                .containsEntry("route_model_id", null);
        assertThat(intake.due(10_000)).as("a waiting attempt is not due").doesNotContain(seeds.account());

        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", sealed.review());
        assertThat(intake.due(10_000)).as("until its recheck").doesNotContain(seeds.account());
        dueNow(waiting);
        AttemptLease late = claim();
        assertThat(late.attemptId()).isEqualTo(waiting);
        assertThat(attemptRow(waiting)).containsEntry("claims", 1);
        assertThat(prepare(late)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        assertThat(commit(late, SILENT))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    /**
     * V9: consent withdrawn after prepare and before a grant makes the dispatch fence refuse, and the holder's report of
     * it fails the request with no outcome.
     */
    @Test
    void shouldRefuseTheDispatchAndFailTheRequestWhenConsentIsWithdrawnAfterPrepare() {
        AttemptLease lease = leased();
        prepare(lease);
        assertThat(current(credential(lease, route))).isTrue();

        owner.update("UPDATE account SET ai_choice = 'NO_AI' WHERE id = ?", seeds.account());

        assertThat(current(credential(lease, route))).isFalse();
        assertThat(commit(lease, new Outcome.Failed(Refusal.CONSENT_CHANGED)))
                .isEqualTo(
                        new CommitResult.Settled(MentorAttempt.EndReason.CONSENT_CHANGED, MentorRequest.State.FAILED));
        assertThat(request(lease))
                .containsEntry("end_reason", "CONSENT_CHANGED")
                .containsEntry("work_outcome", "NOT_RUN");
    }

    /**
     * The fence waits last for the author's membership row, after it holds the attempt. Each row has a person of its own,
     * so both waits run at once.
     */
    @Test
    void shouldRefuseReviewDispatchWhenTheLeaseLapsesDuringTheWaitForARow() throws Exception {
        var waits = new ArrayList<CompletableFuture<?>>();
        for (String held : List.of("attempt", "membership")) {
            newAuthor();
            long account = seeds.account(), workspace = seeds.workspace();
            AttemptLease lease = leased();
            assertThat(prepare(lease)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
            AttemptCredential credential = credential(lease, route);
            assertThat(current(credential)).isTrue();

            Runnable hold = held.equals("attempt")
                    ? () -> owner.queryForList(
                            "SELECT id FROM mentor_attempt WHERE id = ? FOR UPDATE", lease.attemptId())
                    : () -> owner.queryForList(
                            "SELECT account_id FROM membership WHERE account_id = ? AND workspace_id = ? FOR UPDATE",
                            account,
                            workspace);
            waits.add(CompletableFuture.supplyAsync(
                    () -> {
                        try {
                            MentorAttemptLeaseWait.assertRefused(
                                    owner,
                                    lease.attemptId(),
                                    "review dispatch behind the " + held,
                                    hold,
                                    () -> current(credential));
                            return held;
                        } catch (Exception failed) {
                            throw new IllegalStateException(failed);
                        }
                    },
                    Thread::startVirtualThread));
        }
        for (var wait : waits) wait.get(30, TimeUnit.SECONDS);
    }

    /** A new author in a workspace of their own, whose review the next lease is about. */
    private void newAuthor() {
        seeds = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        route = FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L);
        admission = new RouteAdmission.Admitted(route);
    }

    /**
     * V10 and V11: consent withdrawn or the author gone before the commit ends it with that reason. The commit's
     * guards hold the account and the membership shared, so a change that races it waits.
     */
    @ParameterizedTest
    @ValueSource(strings = {"consent", "membership"})
    void shouldEndTheCommitForARevocationBeforeItAndHoldOffOneThatRacesIt(String revoked) {
        AttemptLease lease = leased();
        prepare(lease);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(commit(lease, SILENT))
                    .isEqualTo(
                            new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
            var revocation = CompletableFuture.runAsync(
                    () -> ownerTransaction().executeWithoutResult(inner -> {
                        owner.execute("SET LOCAL lock_timeout = '200ms'");
                        revoke(revoked, seeds);
                    }),
                    Thread::startVirtualThread);
            assertThatThrownBy(() -> revocation.get(30, TimeUnit.SECONDS))
                    .as("the revocation waits for the commit")
                    .hasStackTraceContaining("lock timeout");
            status.setRollbackOnly();
        });

        revoke(revoked, seeds);
        var ended = commit(lease, SILENT);

        boolean consent = revoked.equals("consent");
        assertThat(ended)
                .isEqualTo(new CommitResult.Settled(
                        consent
                                ? MentorAttempt.EndReason.CONSENT_CHANGED
                                : MentorAttempt.EndReason.AUTHORIZATION_CHANGED,
                        MentorRequest.State.FAILED));
        assertThat(request(lease)).containsEntry("end_reason", consent ? "CONSENT_CHANGED" : "OWNER_UNAVAILABLE");
    }

    /** V12: a blocked or erasing author's write fence refuses, so the commit writes nothing. */
    @Test
    void shouldLoseTheCommitWhenTheWriteFenceRefusesTheAuthor() {
        AttemptLease lease = leased();
        prepare(lease);
        for (String status : List.of("BLOCKED", "DELETING")) {
            owner.update("UPDATE account SET status = ? WHERE id = ?", status, seeds.account());

            assertThat(commit(lease, SILENT)).as(status).isEqualTo(new CommitResult.Lost());
        }
        assertThat(attempt(lease)).containsEntry("state", "LEASED");
        assertThat(request(lease)).containsEntry("state", "RUNNING");
    }

    /** V19: a model that the review assignment does not admit fails the request at prepare. */
    @Test
    void shouldFailTheRequestWhenTheModelIsNotAdmitted() {
        admission = new RouteAdmission.Refused("NO_ASSIGNMENT");
        AttemptLease lease = leased();
        double before = ended("failed", "not_admitted", "not_run");

        try (var logs = new LogCapture(MentorReviewSignals.class)) {
            assertThat(prepare(lease))
                    .isEqualTo(new PrepareResult.Refused(
                            MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));

            assertThat(logs.events("mentoring.review.request.ended"))
                    .filteredOn(fields -> Long.toString(seeds.workspace()).equals(fields.get("workspace.id")))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("workspace.id", Long.toString(seeds.workspace()))
                            .containsEntry("mentor.request.state", "failed")
                            .containsEntry("mentor.request.end_reason", "not_admitted")
                            .containsEntry("mentor.request.work", "not_run")
                            .hasSize(9));
        }

        assertThat(ended("failed", "not_admitted", "not_run") - before)
                .as("the refuse path")
                .isEqualTo(1);
        assertThat(request(lease)).containsEntry("end_reason", "NOT_ADMITTED").containsEntry("work_outcome", "NOT_RUN");
        assertThat(attempt(lease)).containsEntry("route_payer", null);
    }

    /**
     * V27 (C5): a commit whose transaction rolls back leaves the attempt held, the request running and no count. The
     * commit that stays counts the request once, with the codes of its decision, and logs its ids and codes only.
     */
    @Test
    void shouldCountAndLogOnlyTheCommitThatStays() {
        AttemptLease lease = leased();
        prepare(lease);
        double before = ended("answered", "reviewed", "not_enabled");

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(commit(lease, SILENT)).isInstanceOf(CommitResult.Settled.class);
            status.setRollbackOnly();
        });
        assertThat(attempt(lease)).containsEntry("state", "LEASED");
        assertThat(request(lease)).containsEntry("state", "RUNNING").containsEntry("work_outcome", null);
        assertThat(ended("answered", "reviewed", "not_enabled"))
                .as("a rolled-back commit counts nothing")
                .isEqualTo(before);

        try (var logs = new LogCapture(MentorReviewSignals.class)) {
            assertThat(commit(lease, SILENT)).isInstanceOf(CommitResult.Settled.class);

            assertThat(logs.events("mentoring.review.request.ended"))
                    .filteredOn(fields -> Long.toString(seeds.workspace()).equals(fields.get("workspace.id")))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("workspace.id", Long.toString(seeds.workspace()))
                            .containsKey("review.id")
                            .containsKey("job.id")
                            .containsEntry("mentor.request.state", "answered")
                            .containsEntry("mentor.request.end_reason", "reviewed")
                            .containsEntry("mentor.request.work", "not_enabled")
                            .containsEntry("mentor.request.advice", "not_enabled")
                            .containsEntry("mentor.request.contact", "not_enabled")
                            .hasSize(9));
        }

        assertThat(ended("answered", "reviewed", "not_enabled") - before).isEqualTo(1);
        assertThat(commit(lease, SILENT)).as("a repeat is lost").isEqualTo(new CommitResult.Lost());
        assertThat(ended("answered", "reviewed", "not_enabled") - before)
                .as("and counts nothing")
                .isEqualTo(1);
    }

    /** V19: lost capacity fails the request as temporary; it counts with its reason and {@code not_run}. */
    @Test
    void shouldCountTheRequestThatACommitFailedWithNoDecision() {
        AttemptLease lease = leased();
        prepare(lease);
        double before = ended("failed", "temporary", "not_run");

        assertThat(commit(lease, new Outcome.Failed(Refusal.CAPACITY)))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.TEMPORARY, MentorRequest.State.FAILED));

        assertThat(request(lease)).containsEntry("end_reason", "TEMPORARY");
        assertThat(ended("failed", "temporary", "not_run") - before).isEqualTo(1);
    }

    /**
     * The recorder writes the basis row once and numbers each edge after the last, with the attempt's owner. It writes
     * no team boundary (policy T1). Follow-up 9: it holds the basis row until its transaction ends, so a second writer of
     * the same attempt waits for the first and numbers its edge after the first's.
     */
    @Test
    void shouldRecordTheBasisOnceAndNumberEachEdgeAfterTheLast() {
        AttemptLease lease = leased();
        Instant read = Instant.parse("2026-11-30T10:00:00Z");

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(seeds.account());
            MentorAttempt attempt = Objects.requireNonNull(entities.find(MentorAttempt.class, lease.attemptId()));
            basis.record(attempt, List.of(new BasisEdge(BasisKind.REVIEW, "r1", null, read)));
            basis.record(
                    attempt,
                    List.of(
                            new BasisEdge(BasisKind.RESULT, "x1", "3", read),
                            new BasisEdge(BasisKind.PROBLEM, "p1", null, null)));
        });

        assertThat(owner.queryForMap("SELECT * FROM mentor_attempt_basis WHERE attempt_id = ?", lease.attemptId()))
                .containsEntry("account_id", seeds.account())
                .containsEntry("owner_kind", "PERSONAL")
                .containsEntry("boundary_at", null)
                .containsEntry("oldest_edge_at", null);
        assertThat(owner.queryForList(
                        "SELECT ordinal || ' ' || kind || ' ' || ref_id || ' ' || coalesce(ref_revision, '-') || ' '"
                                + " || bounded || ' ' || owner_kind || ' ' || account_id"
                                + " FROM mentor_attempt_basis_edge WHERE attempt_id = ? ORDER BY ordinal",
                        String.class,
                        lease.attemptId()))
                .containsExactly(
                        "0 REVIEW r1 - false PERSONAL " + seeds.account(),
                        "1 RESULT x1 3 false PERSONAL " + seeds.account(),
                        "2 PROBLEM p1 - false PERSONAL " + seeds.account());

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            record(lease, new BasisEdge(BasisKind.RESULT, "x2", "3", read));
            // The edge's key check alone takes only a key share, which this lock does not wait for.
            assertThatThrownBy(() -> owner.queryForList(
                            "SELECT 1 FROM mentor_attempt_basis WHERE attempt_id = ? FOR NO KEY UPDATE NOWAIT",
                            Integer.class,
                            lease.attemptId()))
                    .as("another writer waits")
                    .hasStackTraceContaining("could not obtain lock");
        });
        record(lease, new BasisEdge(BasisKind.PROBLEM, "p2", null, null));

        assertThat(owner.queryForList(
                        "SELECT ordinal || ' ' || ref_id FROM mentor_attempt_basis_edge WHERE attempt_id = ?"
                                + " ORDER BY ordinal",
                        String.class,
                        lease.attemptId()))
                .containsExactly("0 r1", "1 x1", "2 p1", "3 x2", "4 p2");
    }

    /**
     * The proxy learns whose attempt a call bills only while that lease epoch holds the attempt: a lost, ended or
     * lapsed lease learns nothing, also when no other holder reclaimed it (follow-up 14).
     */
    @Test
    void shouldNameTheAttemptsOwnerAndReviewOnlyForTheLeaseThatHoldsIt() {
        AttemptLease lease = leased();
        UUID review = (UUID) Objects.requireNonNull(request(lease).get("review_id"));

        assertThat(callSources.source(lease.attemptId(), lease.leaseEpoch()))
                .contains(new MentorCallSources.Source.Personal(seeds.account(), seeds.workspace(), review));
        assertThat(callSources.source(lease.attemptId(), lease.leaseEpoch() + 1))
                .isEmpty();
        lapse(lease);
        assertThat(callSources.source(lease.attemptId(), lease.leaseEpoch()))
                .as("a lapsed lease")
                .isEmpty();
        AttemptLease reclaimed = claim();
        assertThat(callSources.source(reclaimed.attemptId(), reclaimed.leaseEpoch()))
                .isPresent();
        prepare(reclaimed);
        commit(reclaimed, SILENT);
        assertThat(callSources.source(reclaimed.attemptId(), reclaimed.leaseEpoch()))
                .as("an ended lease")
                .isEmpty();
    }

    /**
     * Follow-up 2: a lease whose attempt belongs to another request than the lease names writes nothing. Follow-up 8: a
     * question's outcome on a review request is refused before the commit writes anything.
     */
    @Test
    void shouldWriteNothingForAnotherRequestsLeaseOrAnAnswerOutcome() {
        AttemptLease lease = leased();
        var wrong = new AttemptLease(
                lease.accountId(),
                lease.attemptId(),
                UUID.randomUUID(),
                lease.requestVersion(),
                lease.workClass(),
                lease.leaseEpoch(),
                lease.leaseToken(),
                lease.leasedUntil(),
                lease.last());

        assertThat(prepare(wrong)).isEqualTo(new PrepareResult.Lost());
        assertThat(commit(wrong, SILENT)).isEqualTo(new CommitResult.Lost());
        assertThat(attempt(lease)).containsEntry("state", "LEASED").containsEntry("route_payer", null);
        assertThat(request(lease)).containsEntry("state", "RUNNING");

        prepare(lease);
        assertThatThrownBy(() -> commit(lease, new Outcome.Answered(null, "Use a guard clause.")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("Use a guard clause.");
        assertThat(attempt(lease)).containsEntry("state", "LEASED");
        assertThat(request(lease)).containsEntry("state", "RUNNING");
    }

    /**
     * The proxy's send fence runs the send only while the lease holds the attempt on its frozen route, with the owner's
     * authority: never before prepare froze the route, never on another connection or on the other catalog's model
     * with the same ids, and never after the lease lapsed or consent was withdrawn. The current-attempt check under it
     * refuses the same, and each payer that the frozen route does not name.
     */
    @Test
    void shouldSendOnlyWhileTheFenceHoldsTheAttempt() {
        AttemptLease lease = leased();
        var sent = new AtomicInteger();
        Runnable send = sent::incrementAndGet;

        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(current(credential(lease, route)))
                .as("no route is frozen yet")
                .isFalse();
        prepare(lease);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 99L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.INSTANCE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch() + 1,
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(sent).hasValue(0);
        assertThat(current(
                        credential(lease, FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 99L))))
                .as("another connection")
                .isFalse();
        // Follow-up 6: the payer is part of the route, as the connection is.
        assertThat(current(payer(lease, AttemptCredential.PayerKind.PERSONAL_PURSE, null)))
                .as("the person's purse")
                .isFalse();
        assertThat(current(payer(lease, AttemptCredential.PayerKind.WORKSPACE, seeds.workspace() + 1_000_000)))
                .as("another workspace")
                .isFalse();
        assertThat(current(payer(lease, AttemptCredential.PayerKind.WORKSPACE, seeds.workspace())))
                .isTrue();

        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.SENT);
        assertThat(sent).hasValue(1);

        owner.update("UPDATE account SET ai_choice = 'NO_AI' WHERE id = ?", seeds.account());
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        owner.update("UPDATE account SET ai_choice = 'CLOUD' WHERE id = ?", seeds.account());
        lapse(lease);
        assertThat(current(credential(lease, route))).as("a lapsed lease").isFalse();
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(sent).hasValue(1);
    }

    /**
     * Follow-up 17: the prompt holds the work's public history from its read until the send, so the send fence rechecks
     * the sealed job's receipt, on which that read indexed every copy. A person on the receipt who was erased after the
     * read, or a receipt that an erasure revoked, ends the call of each session before anything is sent.
     */
    @Test
    void shouldSendNothingOnceThePromptsCopiesLostTheirReceipt() {
        AttemptLease lease = leased();
        prepare(lease);
        String subject = "erased-after-the-read-" + UUID.randomUUID();
        // The handoff names the sealed job's receipt; the read indexed this person on it.
        UUID receipt = Objects.requireNonNull(
                owner.queryForObject("SELECT id FROM person_evidence_copy WHERE job_id = ?", UUID.class, sealedJob));
        owner.update(
                "UPDATE person_evidence_copy SET payload = jsonb_set(payload, '{identities}', CAST(? AS jsonb))"
                        + " WHERE id = ?",
                new JsonMapper()
                        .writeValueAsString(
                                List.of(new PersonCopyIdentity("GITHUB", "https://github.com", subject, null))),
                receipt);
        var sent = new AtomicInteger();
        Runnable send = sent::incrementAndGet;
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.SENT);

        owner.update(
                "INSERT INTO identity_restriction(id, provider_id, provider_user_key, provider_team_id, kind)"
                        + " SELECT gen_random_uuid(), p.id, ?, '', 'ERASED' FROM identity_provider p"
                        + " WHERE p.type = 'GITHUB' AND p.server_url = 'https://github.com'",
                subject);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .as("a person erased after the read")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        PRACTICE_PAGE,
                        send))
                .as("the page of a person erased after the read")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);

        owner.update(
                "UPDATE person_evidence_copy SET payload = jsonb_set(payload, '{identities}', '[]') WHERE id = ?",
                receipt);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.SENT);
        owner.update("UPDATE person_evidence_copy SET state = 'ERASED', payload = '{}'::jsonb WHERE id = ?", receipt);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .as("a revoked receipt")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        PRACTICE_PAGE,
                        send))
                .as("the page of a revoked receipt")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(sent).hasValue(2);
    }

    /**
     * Follow-up 17: the prompt holds the work-place handoff from its read until the send, so the send fence rechecks
     * that the handoff is still there. A handoff removed after the read, or one that expired, ends the call before
     * anything is sent. The practice-page session reads no handoff, so its call is still sent, as for a workspace that
     * keeps the copy on the work off.
     */
    @Test
    void shouldSendNothingOnceThePromptsHandoffWasRemoved() {
        AttemptLease lease = leased();
        prepare(lease);
        var sent = new AtomicInteger();
        Runnable send = sent::incrementAndGet;
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.SENT);

        owner.update(
                "UPDATE work_place_handoff SET expires_at = now() - interval '1 second' WHERE job_id = ?", sealedJob);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .as("an expired handoff")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        owner.update("DELETE FROM work_place_handoff WHERE job_id = ?", sealedJob);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .as("a removed handoff")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(sent).hasValue(1);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        PRACTICE_PAGE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.SENT);
        assertThat(sent).hasValue(2);
    }

    /**
     * V6: a newer review of the same work that sealed after the prompt's read ends the call at the send fence, so the
     * older review's feedback never reaches the model. The commit refuses it too, through preparation.
     */
    @Test
    void shouldSendNothingOnceANewerReviewOfTheWorkHasSealed() {
        AttemptLease lease = leased();
        prepare(lease);
        var sent = new AtomicInteger();
        Runnable send = sent::incrementAndGet;
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.SENT);

        owner.update(
                "INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,"
                        + " audience, status, completed_at, sealed_at)"
                        + " SELECT gen_random_uuid(), r.workspace_id, r.item_id, 'ITEM', 'v2', 'REQUEST',"
                        + " r.ordered_at + interval '1 minute', 'ITEM_REVISION', 'PERSONAL', 'COMPLETE', now(), now()"
                        + " FROM review r WHERE r.id = ?",
                request(lease).get("review_id"));

        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        send))
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(sent).hasValue(1);
    }

    /**
     * Follow-up 7: an attempt's work deadline is never after its request's, and a held lease needs its work deadline
     * ahead, so a commit after the request's deadline holds no lease. It writes nothing, and the control pass expires
     * the request. V4: a commit after that writes nothing either.
     */
    @Test
    void shouldLoseACommitAfterTheDeadlineAndLeaveTheExpiryToTheControlPass() {
        AttemptLease lease = leased();
        prepare(lease);
        owner.update(
                "UPDATE mentor_request SET deadline = now() - interval '1 second' WHERE id = ?", lease.requestId());
        owner.update(
                "UPDATE mentor_attempt SET deadline = now() - interval '1 second' WHERE id = ?", lease.attemptId());

        assertThat(commit(lease, SILENT)).isEqualTo(new CommitResult.Lost());
        assertThat(attempt(lease)).containsEntry("state", "LEASED");
        assertThat(request(lease)).containsEntry("state", "RUNNING");

        assertThat(attempts.control(seeds.account(), MentorRequest.Kind.REVIEW, 20))
                .isOne();
        assertThat(request(lease)).containsEntry("state", "EXPIRED").containsEntry("work_outcome", "NOT_RUN");
        assertThat(attempt(lease)).containsEntry("end_reason", "REQUEST_EXPIRED");
        assertThat(records((UUID) Objects.requireNonNull(request(lease).get("review_id"))))
                .containsExactly("PERSON SILENT NOT_WRITTEN", "WORK SILENT NOT_WRITTEN");
        assertThat(commit(lease, SILENT)).as("a late commit").isEqualTo(new CommitResult.Lost());
        assertThat(request(lease)).containsEntry("state", "EXPIRED").containsEntry("work_outcome", "NOT_RUN");
    }

    /** Records one edge for the lease's attempt, in the caller's transaction or its own. */
    private void record(AttemptLease lease, BasisEdge edge) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(seeds.account());
            MentorAttempt attempt = Objects.requireNonNull(entities.find(MentorAttempt.class, lease.attemptId()));
            basis.record(attempt, List.of(edge));
        });
    }

    /**
     * V6 at the commit, through the real preparation: a newer review of the same work that sealed before the commit makes
     * preparation refuse the package as superseded, the whole commit rolls back, and the work outcome superseded is then
     * committed with no feedback.
     */
    @Test
    void shouldCommitSupersededWhenANewerReviewSealedBeforeTheCommit() {
        AttemptLease lease = leased();
        prepare(lease);
        UUID review = (UUID) Objects.requireNonNull(request(lease).get("review_id"));
        owner.update(
                "INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,"
                        + " audience, status, completed_at, sealed_at)"
                        + " SELECT gen_random_uuid(), r.workspace_id, r.item_id, 'ITEM', 'v2', 'REQUEST',"
                        + " r.ordered_at + interval '1 minute', 'ITEM_REVISION', 'PERSONAL', 'COMPLETE', now(), now()"
                        + " FROM review r WHERE r.id = ?",
                review);
        var submitted = new Outcome.Reviewed(
                new ReviewDecision(ReviewOutcome.SUBMITTED, null, ReviewOutcome.NO_CHECK_IN, null),
                List.of(draft(review)),
                List.of());

        assertThatThrownBy(() -> commit(lease, submitted))
                .isInstanceOfSatisfying(
                        OnWorkFeedback.Refused.class,
                        refused -> assertThat(refused.reason()).isEqualTo(OnWorkFeedback.Reason.SUPERSEDED));
        assertThat(attempt(lease)).containsEntry("state", "LEASED");
        assertThat(request(lease)).containsEntry("state", "RUNNING").containsEntry("work_outcome", null);

        assertThat(commit(
                        lease,
                        new Outcome.Reviewed(
                                new ReviewDecision(ReviewOutcome.SUPERSEDED, null, ReviewOutcome.NO_CHECK_IN, null))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(request(lease)).containsEntry("work_outcome", "SUPERSEDED");
        assertThat(owner.queryForObject("SELECT count(*) FROM feedback WHERE review_id = ?", Long.class, review))
                .isZero();
        assertThat(records(review)).containsExactly("PERSON SILENT NEWER_REVIEW", "WORK SILENT NEWER_REVIEW");
    }

    /**
     * V21 (work): the commit holds the review before the request and submits the checked feedback inside it. A refused
     * package rolls the whole commit back, so the attempt stays held and the request running, and the refusal is then
     * committed as the work outcome with no feedback.
     */
    @Test
    void shouldRollTheCommitBackWhenPreparationRefusesTheFeedback() {
        var refusing = mock(OnWorkFeedback.class);
        when(refusing.hold(anyLong(), any())).thenReturn(true);
        when(refusing.submit(anyLong(), any(), anyList()))
                .thenThrow(new OnWorkFeedback.Refused(
                        OnWorkFeedback.Reason.NOT_PUBLISHABLE, "not publishable", new IllegalStateException()));
        var runtime = runtime(rules(refusing));
        AttemptLease lease = leased();
        UUID review = (UUID) Objects.requireNonNull(request(lease).get("review_id"));
        new TransactionTemplate(transactions).execute(status -> runtime.prepare(lease));
        var submitted = new Outcome.Reviewed(
                new ReviewDecision(ReviewOutcome.SUBMITTED, null, ReviewOutcome.NO_CHECK_IN, null),
                List.of(draft(review)),
                List.of());

        assertThatThrownBy(
                        () -> new TransactionTemplate(transactions).execute(status -> runtime.commit(lease, submitted)))
                .isInstanceOf(OnWorkFeedback.Refused.class);
        verify(refusing).hold(seeds.workspace(), review);
        assertThat(attempt(lease)).containsEntry("state", "LEASED");
        assertThat(request(lease)).containsEntry("state", "RUNNING").containsEntry("work_outcome", null);

        var refused = new Outcome.Reviewed(
                new ReviewDecision(ReviewOutcome.GATE_REFUSED, null, ReviewOutcome.NO_CHECK_IN, null));
        CommitResult committed = Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> runtime.commit(lease, refused)));
        assertThat(committed)
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(request(lease))
                .containsEntry("work_outcome", "GATE_REFUSED")
                .containsEntry("advice_outcome", "NOT_RUN")
                .containsEntry("contact_outcome", "NO_CHECK_IN");
    }

    /**
     * The work's part of a review is stored under the live lease. Consent withdrawn after that ends only the person's
     * page: the attempt ends with that reason, and the request stays answered by the stored work.
     */
    @Test
    void shouldAnswerTheRequestByItsStoredWorkWhenConsentIsWithdrawnAfterIt() {
        var feedback = submitting();
        var runtime = runtime(rules(feedback));
        AttemptLease lease = leased();
        new TransactionTemplate(transactions).execute(status -> runtime.prepare(lease));
        assertThat(intake.workKept(lease)).isFalse();
        double answered = ended("answered", "reviewed", "submitted");

        assertThat(inTransaction(() -> runtime.keepWork(lease, submitted(lease))))
                .isEqualTo(new CommitResult.WorkKept());

        assertThat(attempt(lease)).containsEntry("state", "LEASED");
        assertThat(request(lease))
                .containsEntry("state", "RUNNING")
                .containsEntry("work_outcome", "SUBMITTED")
                .containsEntry("advice_outcome", null);
        assertThat(intake.workKept(lease)).isTrue();
        owner.update("UPDATE account SET ai_choice = 'NO_AI' WHERE id = ?", seeds.account());
        var page = new Outcome.Reviewed(
                new ReviewDecision(null, ReviewOutcome.SUBMITTED, ReviewOutcome.NO_CHECK_IN, null),
                List.of(),
                List.of(draft((UUID) Objects.requireNonNull(request(lease).get("review_id")))));

        assertThat(commitWith(runtime, lease, page))
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.CONSENT_CHANGED, MentorRequest.State.ANSWERED));

        verify(feedback).submit(anyLong(), any(), anyList());
        assertThat(request(lease))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", "REVIEWED")
                .containsEntry("work_outcome", "SUBMITTED")
                .containsEntry("advice_outcome", "NOT_RUN");
        assertThat(ended("answered", "reviewed", "submitted") - answered).isEqualTo(1);
        assertThat(records((UUID) Objects.requireNonNull(request(lease).get("review_id"))))
                .contains("PERSON SILENT PERSON_NOT_ELIGIBLE");
    }

    /**
     * Stored work outlives the attempt's claims: a reclaim still reads it as stored, cannot store it twice, and the
     * control pass that ends the attempt for good leaves the request answered by it.
     */
    @Test
    void shouldKeepTheStoredWorkWhenTheAttemptsClaimsRunOut() {
        var feedback = submitting();
        var runtime = runtime(rules(feedback));
        AttemptLease first = leased();
        new TransactionTemplate(transactions).execute(status -> runtime.prepare(first));
        assertThat(inTransaction(() -> runtime.keepWork(first, submitted(first))))
                .isEqualTo(new CommitResult.WorkKept());
        lapse(first);
        AttemptLease second = claim();
        assertThat(intake.workKept(second)).isTrue();
        assertThatThrownBy(() -> inTransaction(() -> runtime.keepWork(second, submitted(second))))
                .isInstanceOf(IllegalStateException.class);
        lapse(second);
        owner.update("UPDATE mentor_attempt SET claims = ? WHERE id = ?", MentorAttempt.MAX_CLAIMS, second.attemptId());

        assertThat(inTransaction(() -> runtime.control(seeds.account(), MentorRequest.Kind.REVIEW, 20)))
                .isOne();

        verify(feedback).submit(anyLong(), any(), anyList());
        assertThat(attempt(second)).containsEntry("end_reason", "ATTEMPTS_EXHAUSTED");
        assertThat(request(second))
                .containsEntry("state", "ANSWERED")
                .containsEntry("work_outcome", "SUBMITTED")
                .containsEntry("advice_outcome", "NOT_RUN");
    }

    /** Work whose receipt lost a person's copy before it was stored ends the attempt with nothing stored. */
    @Test
    void shouldStoreNoWorkWhenAPersonOnTheReceiptWasErasedBeforeIt() {
        var feedback = submitting();
        var runtime = runtime(rules(feedback));
        AttemptLease lease = leased();
        new TransactionTemplate(transactions).execute(status -> runtime.prepare(lease));
        assertThat(owner.update(
                        "UPDATE person_evidence_copy SET state = 'ERASED', payload = '{}'::jsonb WHERE job_id = ?",
                        sealedJob))
                .isPositive();

        assertThat(inTransaction(() -> runtime.keepWork(lease, submitted(lease))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED));

        verify(feedback, never()).submit(anyLong(), any(), anyList());
        assertThat(request(lease)).containsEntry("state", "FAILED").containsEntry("work_outcome", "NOT_RUN");
    }

    /**
     * P2-1 and P2-4: a team AI rule turned off, a consent withdrawn during the call, or a review that no longer routes to
     * its frozen model (a narrowed AI choice, a repointed binding, a disabled model) stops the send and fails the commit,
     * so no call is made and no feedback is written.
     */
    @Test
    void shouldStopTheSendAndSubmitNoFeedbackWhenAGuardFailsTheRequest() {
        var feedback = submitting();
        var runtime = runtime(rules(feedback));
        AttemptLease lease = leased();
        new TransactionTemplate(transactions).execute(status -> runtime.prepare(lease));
        assertThat(current(runtime, credential(lease, route))).isTrue();

        teamAiPermits = false;
        assertThat(current(runtime, credential(lease, route)))
                .as("the team AI rule")
                .isFalse();
        assertThat(rolledBack(() -> runtime.commit(lease, submitted(lease))))
                .as("the team AI rule")
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.AUTHORIZATION_CHANGED, MentorRequest.State.FAILED));
        teamAiPermits = true;

        owner.update("UPDATE account SET ai_choice = 'NO_AI' WHERE id = ?", seeds.account());
        assertThat(rolledBack(() -> runtime.commit(lease, submitted(lease))))
                .as("a consent withdrawn during the call")
                .isEqualTo(
                        new CommitResult.Settled(MentorAttempt.EndReason.CONSENT_CHANGED, MentorRequest.State.FAILED));
        owner.update("UPDATE account SET ai_choice = 'CLOUD' WHERE id = ?", seeds.account());
        assertThat(current(runtime, credential(lease, route))).isTrue();

        routesNow = false;

        assertThat(current(runtime, credential(lease, route))).isFalse();
        assertThat(commitWith(runtime, lease, submitted(lease)))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        verify(feedback, never()).submit(anyLong(), any(), anyList());
        assertThat(request(lease)).containsEntry("end_reason", "NOT_ADMITTED").containsEntry("work_outcome", "NOT_RUN");
    }

    /**
     * P1: a call's ledger row is written only under the copy fence and the owner's write fence. The hold fails for an
     * owner whose writes are refused, for a lapsed lease, and for an erasure admitted while the call waited for it.
     */
    @Test
    void shouldHoldACallsLedgerRowOnlyWhileTheOwnersWritesAreAdmitted() throws Exception {
        AttemptLease lapsed = leased();
        assertThat(holdForCall(lapsed)).isTrue();
        lapse(lapsed);
        assertThat(holdForCall(lapsed)).as("a lapsed lease").isFalse();
        AttemptLease lease = claim();
        assertThat(holdForCall(lease)).isTrue();

        // An erasure admits last, because an account that is being deleted never becomes active again.
        var writes = new TransactionTemplate(transactions);
        var erasure = HeldTransaction.holdIn(writes, jdbc, () -> {
            copies.holdForErasure();
            jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", seeds.account());
        });
        var caller = new AtomicInteger();
        var call = CompletableFuture.supplyAsync(
                () -> writes.execute(status -> {
                    caller.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    return callSources.holdForCall(lease.attemptId(), lease.leaseEpoch());
                }),
                Thread::startVirtualThread);
        // Calls of other tests wait for the fence too, so the wait of this one is what releases the erasure.
        await().atMost(Duration.ofSeconds(20))
                .until(() -> call.isDone() || (caller.get() != 0 && erasure.blocks(caller.get())));
        erasure.commitAfter(
                call,
                () -> assertThat(call)
                        .as("the call waits for the erasure's fence")
                        .isNotDone());
        assertThat(call.get(10, TimeUnit.SECONDS))
                .as("the erasure admitted while the call waited")
                .isFalse();
    }

    /**
     * Opus re-check B1: the runner lists an account only while it has an attempt to claim now. An attempt under a live
     * lease, such as one that waits out a passing provider error, takes no runner slot; once the lease lapses, the
     * account is listed again. A person's reviews are of different work, so one that runs does not hold the next one
     * back. 1b-1 review note: a claim of one kind takes only that kind's attempts.
     */
    @Test
    void shouldListAnAccountForTheRunnerOnlyWhileItHasAnAttemptToClaim() {
        seeds.event(seeds.sealed("MENTOR"), "now()");
        assertThat(withoutErasure(() -> intake.admit(seeds.account(), 20))).isOne();
        assertThat(intake.due(10_000)).as("a queued attempt").contains(seeds.account());

        assertThat(claim(MentorRequest.Kind.MESSAGE)).as("another kind").isEmpty();
        List<AttemptLease> own = claim(MentorRequest.Kind.REVIEW);
        assertThat(own).as("its own kind").hasSize(1);
        AttemptLease running = own.getFirst();
        assertThat(intake.due(10_000)).as("a live lease").doesNotContain(seeds.account());

        seeds.event(seeds.sealed("MENTOR"), "now()");
        assertThat(withoutErasure(() -> intake.admit(seeds.account(), 20))).isOne();
        assertThat(intake.due(10_000)).as("another review runs").contains(seeds.account());
        assertThat(claim(MentorRequest.Kind.REVIEW))
                .singleElement()
                .extracting(AttemptLease::attemptId)
                .isNotEqualTo(running.attemptId());
        assertThat(intake.due(10_000)).as("both reviews run").doesNotContain(seeds.account());

        lapse(running);
        assertThat(intake.due(10_000)).as("a lapsed lease with claims left").contains(seeds.account());
    }

    /**
     * A work place's request, from its inbox to its decision. The work place is listed while its event waits and due once
     * intake queued its attempt. While the sealed review still runs, the claim takes no lease and spends no claim, and
     * the work place leaves the due listing until one runner tick passed. Once the review ended, the claim takes the
     * attempt with its first claim and prepare freezes the admitted route. The call source names the work place and no
     * person, and the fence holds only that lease on that route.
     */
    @Test
    void shouldPrepareAWorkPlacesRequestOnlyOnceItsReviewEndedAndFenceItsSendToTheFrozenRoute() {
        var sealed = seeds.running("WORK_PLACE");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        var place = seeds.placeEvent(sealed);
        assertThat(places.places(new ReviewScope.WorkPlace(place.workspaceId(), place.workPlaceId() - 1), 1))
                .containsExactly(place);
        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();
        assertThat(places.due(10_000)).contains(place);
        UUID waiting =
                UUID.fromString(String.valueOf(attemptOfReview(sealed.review()).get("id")));

        assertThat(claim(places, place)).isEmpty();
        assertThat(admissions).isZero();
        assertThat(attemptRow(waiting))
                .containsEntry("state", "QUEUED")
                .containsEntry("claims", 0)
                .containsEntry("route_model_id", null);
        assertThat(places.due(10_000)).as("a waiting attempt is not due").doesNotContain(place);

        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", sealed.review());
        dueNow(waiting);
        WorkPlaceAttemptLease late = placeClaim(place);
        assertThat(late.attemptId()).isEqualTo(waiting);
        assertThat(attemptRow(waiting)).containsEntry("claims", 1);
        assertThat(places.due(10_000))
                .as("a live lease leaves the work place out")
                .doesNotContain(place);
        assertThat(placePrepare(late)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        assertThat(admissions).isOne();
        assertThat(attemptRow(late.attemptId()))
                .containsEntry("route_payer", "WORKSPACE")
                .containsEntry("route_workspace_id", seeds.workspace())
                .containsEntry("route_model_catalog", "WORKSPACE")
                .containsEntry("route_model_id", 11L)
                .containsEntry("route_connection_id", 12L);

        var source = callSourceRows
                .source(late.attemptId(), late.leaseEpoch(), clock.instant())
                .orElseThrow();
        assertThat(source.getOwnerKind()).isEqualTo("WORK_PLACE");
        assertThat(source.getWorkspaceId()).isEqualTo(seeds.workspace());
        assertThat(source.getWorkPlaceId()).isEqualTo(place.workPlaceId());
        assertThat(source.getReviewId()).isEqualTo(sealed.review());
        assertThat(source.getAccountId()).isNull();

        assertThat(placeCurrent(late, 11L, 12L))
                .hasValueSatisfying(review -> assertThat(review.reviewId()).isEqualTo(sealed.review()));
        assertThat(placeCurrent(late, ModelCatalog.INSTANCE, 11L, 12L))
                .as("the instance catalog's model with the same ids")
                .isEmpty();
        assertThat(placeCurrent(late, 21L, 12L)).as("another model").isEmpty();
        assertThat(placeCurrent(late, 11L, 22L)).as("another connection").isEmpty();
        assertThat(placeCurrent(
                        new WorkPlaceAttemptLease(
                                place,
                                late.attemptId(),
                                late.requestId(),
                                late.requestVersion(),
                                late.leaseEpoch() - 1,
                                late.leaseToken(),
                                late.leasedUntil(),
                                late.last()),
                        11L,
                        12L))
                .as("an earlier epoch")
                .isEmpty();
        var sent = new AtomicInteger();
        assertThat(dispatch.send(
                        late.attemptId(),
                        late.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        sent::incrementAndGet))
                .isEqualTo(MentorDispatchFence.Admission.SENT);
        assertThat(sent).hasValue(1);

        assertThat(placeCommit(
                        late, new Outcome.Reviewed(new ReviewDecision(ReviewOutcome.NOTHING_TO_SAY, null, null, null))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(owner.queryForMap("SELECT * FROM mentor_request WHERE id = ?", late.requestId()))
                .containsEntry("owner_kind", "WORK_PLACE")
                .containsEntry("work_outcome", "NOTHING_TO_SAY");
        assertThat(records(sealed.review())).containsExactly("WORK SILENT NO_FEEDBACK");
    }

    /**
     * The mentor decides only a complete or partial review. A person's review that failed or was cancelled ends its
     * request as REVIEW_NOT_COMPLETED at prepare: no route is asked for or frozen, and the send fence refuses.
     */
    @ParameterizedTest
    @CsvSource({"FAILED, EXECUTION_FAILED", "CANCELLED, CANCELLED_BY_ADMIN"})
    void shouldEndTheRequestWithoutACallWhenItsReviewDidNotComplete(String status, String stopReason) {
        var sealed = seeds.ended("MENTOR", status, stopReason);
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        seeds.event(sealed, "now()");
        assertThat(withoutErasure(() -> intake.admit(seeds.account(), 20))).isOne();
        AttemptLease lease = claim();

        assertThat(prepare(lease))
                .isEqualTo(new PrepareResult.Refused(
                        MentorAttempt.EndReason.REVIEW_NOT_COMPLETED, MentorRequest.State.FAILED));
        assertThat(admissions).isZero();
        assertThat(attempt(lease))
                .containsEntry("state", "ENDED")
                .containsEntry("end_reason", "REVIEW_NOT_COMPLETED")
                .containsEntry("route_model_id", null);
        assertThat(request(lease)).containsEntry("state", "FAILED").containsEntry("end_reason", "REVIEW_NOT_COMPLETED");
        assertThat(records(sealed.review()))
                .containsExactly("PERSON SILENT REVIEW_NOT_FINISHED", "WORK SILENT REVIEW_NOT_FINISHED");
        var sent = new AtomicInteger();
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        sent::incrementAndGet))
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(sent).hasValue(0);
    }

    /** The same for a work place's review, through its own runtime. */
    @Test
    void shouldEndAWorkPlacesRequestWithoutACallWhenItsReviewDidNotComplete() {
        var sealed = seeds.ended("WORK_PLACE", "FAILED", "EXECUTION_FAILED");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        var place = seeds.placeEvent(sealed);
        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();
        WorkPlaceAttemptLease lease = placeClaim(place);

        assertThat(placePrepare(lease))
                .isEqualTo(new PrepareResult.Refused(
                        MentorAttempt.EndReason.REVIEW_NOT_COMPLETED, MentorRequest.State.FAILED));
        assertThat(admissions).isZero();
        assertThat(attemptRow(lease.attemptId()))
                .containsEntry("state", "ENDED")
                .containsEntry("end_reason", "REVIEW_NOT_COMPLETED")
                .containsEntry("route_model_id", null);
        assertThat(owner.queryForMap("SELECT * FROM mentor_request WHERE id = ?", lease.requestId()))
                .containsEntry("owner_kind", "WORK_PLACE")
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "REVIEW_NOT_COMPLETED");
        assertThat(records(sealed.review())).containsExactly("WORK SILENT REVIEW_NOT_FINISHED");
        var sent = new AtomicInteger();
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        sent::incrementAndGet))
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(sent).hasValue(0);
    }

    /** A work place has no private feedback, so its review still opens nothing two hours after the seal. */
    @Test
    void shouldOpenNothingForAWorkPlacesReviewAfterTheCopyDeadline() {
        var sealed = seeds.sealed("WORK_PLACE");
        var place = seeds.placeEvent(sealed);
        owner.update(
                "UPDATE mentor_event SET occurred_at = now() - interval '3 hours' WHERE review_id = ?",
                sealed.review());

        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();

        assertThat(owner.queryForList(
                        "SELECT disposition || ' ' || reason FROM mentor_event WHERE review_id = ?",
                        String.class,
                        sealed.review()))
                .containsExactly("RECORDED EXPIRED");
    }

    /** An outage spends no claim of a work place either: each returned claim keeps its lease until it lapses. */
    @Test
    void shouldClaimAWorkPlacesReviewAgainAfterMoreOutagesThanItHasClaims() {
        var sealed = seeds.sealed("WORK_PLACE");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        var place = seeds.placeEvent(sealed);
        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();

        for (int outage = 0; outage <= MentorAttempt.MAX_CLAIMS; outage++) {
            WorkPlaceAttemptLease lease = placeClaim(place);
            new TransactionTemplate(transactions).executeWithoutResult(status -> places.returnClaim(lease));

            assertThat(attemptRow(lease.attemptId()))
                    .containsEntry("state", "LEASED")
                    .containsEntry("claims", 0);
            assertThat(withoutErasure(() -> places.claim(place, LEASE))).isEmpty();
            lapse(lease.attemptId());
            assertThat(withoutErasure(() -> places.control(place, 20))).isZero();
        }

        for (int claim = 1; claim <= MentorAttempt.MAX_CLAIMS; claim++) {
            var lease = placeClaim(place);
            assertThat(attemptRow(lease.attemptId())).containsEntry("claims", claim);
            assertThat(lease.last()).as("claim " + claim).isEqualTo(claim == MentorAttempt.MAX_CLAIMS);
            lapse(lease.attemptId());
        }
    }

    /** An event that opens no request still ends the record of the work, so nobody waits for feedback on it. */
    @Test
    void shouldSayWhyAWorkPlacesEventThatExpiredWroteNothing() {
        var sealed = seeds.sealed("WORK_PLACE");
        var place = seeds.placeEvent(sealed);
        owner.update(
                "UPDATE mentor_event SET occurred_at = now() - interval '30 days' WHERE review_id = ?",
                sealed.review());

        double before = notWritten("on_work");

        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();

        assertThat(owner.queryForObject(
                        "SELECT reason FROM mentor_event WHERE review_id = ?", String.class, sealed.review()))
                .isEqualTo("EXPIRED");
        assertThat(records(sealed.review())).containsExactly("WORK SILENT NOT_WRITTEN");
        assertThat(notWritten("on_work")).isEqualTo(before + 1);
    }

    /** The control pass ends a work place's request that nobody answered in time, and the record of the work with it. */
    @Test
    void shouldSayWhyAWorkPlacesRequestThatExpiredWroteNothing() {
        var sealed = seeds.running("WORK_PLACE");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        var place = seeds.placeEvent(sealed);
        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();
        owner.update(
                "UPDATE mentor_request SET deadline = now() - interval '1 second' WHERE review_id = ?",
                sealed.review());

        double before = notWritten("on_work");

        assertThat(withoutErasure(() -> places.control(place, 20))).isOne();

        assertThat(records(sealed.review())).containsExactly("WORK SILENT NOT_WRITTEN");
        assertThat(notWritten("on_work")).isEqualTo(before + 1);
    }

    /**
     * However a person's request ends without feedback for the work, the comment that requested the review gets its
     * answer then, and not before. A blocked person's request too: the answer writes nothing of the person.
     */
    @ParameterizedTest
    @ValueSource(strings = {"answered", "kept", "refused", "overdue", "blocked"})
    void shouldAnswerTheRequestingCommentOnceTheMentorPostsNothing(String end) {
        AttemptLease lease = leased();
        UUID review = (UUID) Objects.requireNonNull(request(lease).get("review_id"));
        seeds.requestedByComment(review);
        if (end.equals("refused")) {
            owner.update("UPDATE account SET ai_choice = 'NO_AI' WHERE id = ?", seeds.account());
            assertThat(prepare(lease)).isInstanceOf(PrepareResult.Refused.class);
        } else {
            assertThat(prepare(lease)).isInstanceOf(PrepareResult.Prepared.class);
            assertThat(seeds.commentAnswers()).isZero();
            switch (end) {
                case "answered" -> assertThat(commit(lease, SILENT)).isInstanceOf(CommitResult.Settled.class);
                case "kept" ->
                    assertThat(inTransaction(() -> reviews.keepWork(
                                    lease,
                                    new Outcome.Reviewed(
                                            new ReviewDecision(ReviewOutcome.NOTHING_TO_SAY, null, null, null)))))
                            .isEqualTo(new CommitResult.WorkKept());
                default -> {
                    if (end.equals("blocked"))
                        owner.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", seeds.account());
                    exhaust(lease.attemptId());
                    assertThat(withoutErasure(() -> reviews.control(seeds.account(), MentorRequest.Kind.REVIEW, 20)))
                            .isOne();
                }
            }
        }

        await().atMost(ANSWER_WAIT).until(() -> seeds.commentAnswers() == 1);
    }

    /** The same for a work place's request. */
    @ParameterizedTest
    @ValueSource(strings = {"answered", "refused", "overdue"})
    void shouldAnswerTheRequestingCommentOnceAWorkPlacePostsNothing(String end) {
        var sealed = seeds.sealed("WORK_PLACE");
        seeds.requestedByComment(sealed.review());
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        var place = seeds.placeEvent(sealed);
        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();
        WorkPlaceAttemptLease lease = placeClaim(place);
        assertThat(seeds.commentAnswers()).isZero();
        if (end.equals("refused")) {
            teamAiPermits = false;
            assertThat(placePrepare(lease)).isInstanceOf(PrepareResult.Refused.class);
        } else {
            assertThat(placePrepare(lease)).isInstanceOf(PrepareResult.Prepared.class);
            if (end.equals("answered")) {
                assertThat(placeCommit(
                                lease,
                                new Outcome.Reviewed(
                                        new ReviewDecision(ReviewOutcome.NOTHING_TO_SAY, null, null, null))))
                        .isInstanceOf(CommitResult.Settled.class);
            } else {
                exhaust(lease.attemptId());
                assertThat(withoutErasure(() -> places.control(place, 20))).isOne();
            }
        }

        await().atMost(ANSWER_WAIT).until(() -> seeds.commentAnswers() == 1);
    }

    /** The attempt's lease lapsed on its last claim. */
    private void exhaust(UUID attempt) {
        lapse(attempt);
        owner.update("UPDATE mentor_attempt SET claims = ? WHERE id = ?", MentorAttempt.MAX_CLAIMS, attempt);
    }

    /**
     * The work place's send fence refuses while its workspace is suspended, once the lease lapsed, and once a newer
     * review of the work has sealed: nothing is sent.
     */
    @Test
    void shouldSendNothingForAWorkPlaceOnceItsWorkspaceItsLeaseOrItsReviewNoLongerHolds() {
        var sealed = seeds.sealed("WORK_PLACE");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        var place = seeds.placeEvent(sealed);
        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();
        WorkPlaceAttemptLease lease = placeClaim(place);
        assertThat(placePrepare(lease)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        var sent = new AtomicInteger();
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        sent::incrementAndGet))
                .isEqualTo(MentorDispatchFence.Admission.SENT);

        owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", seeds.workspace());
        assertThat(placeCurrent(lease, 11L, 12L)).as("a suspended workspace").isEmpty();
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        sent::incrementAndGet))
                .as("a suspended workspace")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        owner.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", seeds.workspace());

        lapse(lease.attemptId());
        assertThat(placeCurrent(lease, 11L, 12L))
                .as("the same epoch under a lapsed lease")
                .isEmpty();
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        sent::incrementAndGet))
                .as("a lapsed lease")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        owner.update(
                "UPDATE mentor_attempt SET leased_until = now() + interval '5 minutes' WHERE id = ?",
                lease.attemptId());
        assertThat(sent).hasValue(1);
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        sent::incrementAndGet))
                .as("the same lease while it runs")
                .isEqualTo(MentorDispatchFence.Admission.SENT);

        owner.update(
                "INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,"
                        + " audience, status, completed_at, sealed_at)"
                        + " SELECT gen_random_uuid(), r.workspace_id, r.item_id, 'ITEM', 'v2', 'REQUEST',"
                        + " r.ordered_at + interval '1 minute', 'ITEM_REVISION', 'PERSONAL', 'COMPLETE', now(),"
                        + " now() FROM review r WHERE r.id = ?",
                sealed.review());
        assertThat(dispatch.send(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        FrozenRoute.workspace(seeds.workspace(), ModelCatalog.WORKSPACE, 11L, 12L),
                        WORK_PLACE,
                        sent::incrementAndGet))
                .as("a newer sealed review")
                .isEqualTo(MentorDispatchFence.Admission.ENDED);
        assertThat(sent).hasValue(2);
    }

    /** A refused answer stores its step on a work place's request too, beside the work outcome and no other outcome. */
    @Test
    void shouldStoreTheStepThatRefusedAWorkPlacesAnswer() {
        var sealed = seeds.sealed("WORK_PLACE");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        var place = seeds.placeEvent(sealed);
        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();
        WorkPlaceAttemptLease lease = placeClaim(place);
        assertThat(placePrepare(lease)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        double before = notWritten("on_work");

        assertThat(placeCommit(
                        lease,
                        new Outcome.Reviewed(new ReviewDecision(
                                ReviewOutcome.CHECK_REFUSED,
                                null,
                                null,
                                null,
                                WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID))))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(owner.queryForMap("SELECT * FROM mentor_request WHERE id = ?", lease.requestId()))
                .containsEntry("work_outcome", "CHECK_REFUSED")
                .containsEntry("work_refusal", "DRAFT_INVALID")
                .containsEntry("contact_outcome", null);
        assertThat(notWritten("on_work")).isEqualTo(before + 1);
    }

    /** Whoever reads the work sees one reason for a setting and for a cause that can be private, and nothing failed. */
    @ParameterizedTest
    @CsvSource({
        "NOTHING_TO_SAY,",
        "NOT_ENABLED,",
        "NO_LINKED_AUTHOR,",
        "HANDOFF_EXPIRED,",
        "CHECK_REFUSED, COPY_UNAVAILABLE",
        "CHECK_REFUSED, PLACE_GONE"
    })
    void shouldRecordOneReasonForASettingAndACauseThatCanBePrivate(
            ReviewOutcome outcome, WorkPlaceCompositions.@Nullable CheckRefusal refusal) {
        var sealed = seeds.sealed("WORK_PLACE");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        var place = seeds.placeEvent(sealed);
        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();
        WorkPlaceAttemptLease lease = placeClaim(place);
        assertThat(placePrepare(lease)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        double before = notWritten("on_work");

        var _ = placeCommit(lease, new Outcome.Reviewed(new ReviewDecision(outcome, null, null, null, refusal)));

        assertThat(records(sealed.review())).containsExactly("WORK SILENT NO_FEEDBACK");
        assertThat(notWritten("on_work")).isEqualTo(before);
    }

    private double notWritten(String destination) {
        return registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                .tags("destination", destination, "state", "withheld", "reason", "not_written")
                .counter()
                .count();
    }

    private List<@Nullable String> records(UUID review) {
        return owner.queryForList(
                "SELECT concat_ws(' ', audience, state, reason) FROM review_feedback WHERE review_id = ? ORDER BY audience",
                String.class,
                review);
    }

    private boolean holdForCall(AttemptLease lease) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactions)
                .execute(status -> callSources.holdForCall(lease.attemptId(), lease.leaseEpoch())));
    }

    /** Feedback preparation that accepts every package, so a test can see whether the commit submitted one. */
    private static OnWorkFeedback submitting() {
        var feedback = mock(OnWorkFeedback.class);
        when(feedback.hold(anyLong(), any())).thenReturn(true);
        return feedback;
    }

    private Outcome.Reviewed submitted(AttemptLease lease) {
        UUID review = (UUID) Objects.requireNonNull(request(lease).get("review_id"));
        return new Outcome.Reviewed(
                new ReviewDecision(ReviewOutcome.SUBMITTED, null, ReviewOutcome.NO_CHECK_IN, null),
                List.of(draft(review)),
                List.of());
    }

    /** The commit in a transaction that then rolls back, so the lease still holds the attempt. */
    private CommitResult rolledBack(Supplier<CommitResult> commit) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            status.setRollbackOnly();
            return commit.get();
        }));
    }

    private CommitResult commitWith(MentorAttempts runtime, AttemptLease lease, Outcome outcome) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> runtime.commit(lease, outcome)));
    }

    private boolean current(MentorAttempts runtime, AttemptCredential credential) {
        return Boolean.TRUE.equals(
                new TransactionTemplate(transactions).execute(status -> runtime.current(credential)));
    }

    /** Feedback for the work of the review; preparation is mocked, so only its shape matters. */
    private FeedbackDraft draft(UUID review) {
        return new FeedbackDraft(
                UUID.randomUUID(),
                seeds.workspace(),
                review,
                null,
                seeds.account(),
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                null,
                "A note on the work.",
                List.of(),
                List.of(),
                Map.of(),
                null,
                null);
    }

    /** A review request opened by intake, and its one background attempt leased. Its sealed job holds a receipt. */
    private AttemptLease leased() {
        var sealed = seeds.sealed("MENTOR");
        sealedJob = sealed.job();
        seeds.receipt(sealedJob, List.of());
        seeds.handoff(sealedJob);
        seeds.event(sealed, "now()");
        assertThat(withoutErasure(() -> intake.admit(seeds.account(), 20))).isOne();
        return claim();
    }

    /**
     * One claim. A claim passes over an owner row that another writer holds, as a sweep over all people does, so this one
     * first waits for the row: what it then leases or refuses is the rule's answer.
     */
    private List<AttemptLease> claim(MentorRequest.@Nullable Kind kind) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            assertThat(removals.holdForAccount(seeds.account(), Removals.AccountWrite.CONTENT))
                    .isTrue();
            owners.ofJob(seeds.account());
            assertThat(attemptRows.lockOwner(seeds.account())).isPresent();
            return kind == null
                    ? attempts.claim(seeds.account(), WorkClass.BACKGROUND, 1, LEASE)
                    : attempts.claim(seeds.account(), kind, WorkClass.BACKGROUND, 1, LEASE);
        }));
    }

    private AttemptLease claim() {
        var leases = claim(null);
        assertThat(leases).hasSize(1);
        return leases.getFirst();
    }

    /** Prepare in its own transaction, as the runner calls it, or inside the caller's. */
    private PrepareResult prepare(AttemptLease lease) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> reviews.prepare(lease)));
    }

    /** The commit in its own transaction, or inside the caller's. */
    private CommitResult commit(AttemptLease lease, Outcome outcome) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> reviews.commit(lease, outcome)));
    }

    private void lapse(AttemptLease lease) {
        lapse(lease.attemptId());
    }

    private void lapse(UUID attempt) {
        owner.update("UPDATE mentor_attempt SET leased_until = now() - interval '1 second' WHERE id = ?", attempt);
    }

    /**
     * The work place's due times and leases are written with the application clock, so the due listing and the call
     * source judge them by that clock, also when it runs apart from the database clock, as an evaluation's clock does.
     */
    @Test
    void shouldJudgeAWorkPlacesDueTimeAndLeaseByTheApplicationClock() {
        // Less than the reference's lifetime, which the seal's own time starts.
        var ahead = Clock.offset(clock, Duration.ofMinutes(10));
        var aheadPlaces = new MentorWorkPlaceAttempts(
                placeRows,
                workspaceLocks,
                copies,
                owners,
                reviewKeys,
                authority,
                rules(onWork),
                onWork,
                ahead,
                exhausted,
                endings);
        var sealed = seeds.running("WORK_PLACE");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", sealed.review());
        var place = seeds.placeEvent(sealed);
        assertThat(withoutErasure(() -> aheadPlaces.admit(place, 20))).isOne();

        assertThat(aheadPlaces.due(10_000))
                .as("due by the clock that wrote its due time")
                .contains(place);
        WorkPlaceAttemptLease lease = claim(aheadPlaces, place).orElseThrow();
        assertThat(aheadPlaces.due(10_000))
                .as("a live lease leaves the work place out")
                .doesNotContain(place);
        assertThat(callSourceRows.source(lease.attemptId(), lease.leaseEpoch(), ahead.instant()))
                .as("the lease is live by the application clock")
                .isPresent();
        assertThat(callSourceRows.source(
                        lease.attemptId(),
                        lease.leaseEpoch(),
                        lease.leasedUntil().plusSeconds(1)))
                .as("the lease lapsed by the application clock, though the database clock is earlier")
                .isEmpty();
    }

    /**
     * During a rolling upgrade the previous release reads a call's source through the two-argument function. It still
     * names a person's attempt, and never a work place's, which that release cannot read.
     */
    @Test
    void shouldNameOnlyAPersonsAttemptToThePreviousReleasesCallSource() {
        AttemptLease personal = leased();
        assertThat(previousReleaseSource(personal.attemptId(), personal.leaseEpoch()))
                .containsExactly(seeds.account());

        var sealed = seeds.running("WORK_PLACE");
        seeds.receipt(sealed.job(), List.of());
        seeds.handoff(sealed.job());
        owner.update("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = ?", sealed.review());
        var place = seeds.placeEvent(sealed);
        assertThat(withoutErasure(() -> places.admit(place, 20))).isOne();
        WorkPlaceAttemptLease lease = placeClaim(place);
        assertThat(callSourceRows.source(lease.attemptId(), lease.leaseEpoch(), clock.instant()))
                .isPresent();
        assertThat(previousReleaseSource(lease.attemptId(), lease.leaseEpoch())).isEmpty();
    }

    private List<@Nullable Long> previousReleaseSource(UUID attempt, long epoch) {
        return owner.queryForList("SELECT account_id FROM public.mentor_call_source(?, ?)", Long.class, attempt, epoch);
    }

    /** As if the attempt's recheck passed. */
    private void dueNow(UUID attempt) {
        owner.update("UPDATE mentor_attempt SET due_at = now() - interval '1 second' WHERE id = ?", attempt);
    }

    private Map<String, @Nullable Object> attemptOfReview(UUID review) {
        return owner.queryForMap(
                "SELECT a.* FROM mentor_attempt a JOIN mentor_request r ON r.id = a.request_id WHERE r.review_id = ?",
                review);
    }

    /** One claim of the work place. It first waits for what it would pass over while another writer holds it. */
    private Optional<WorkPlaceAttemptLease> claim(MentorWorkPlaceAttempts attempts, ReviewScope.WorkPlace place) {
        return withoutErasure(() -> {
            assertThat(workspaceLocks.holdActive(place.workspaceId())).isTrue();
            var _ = placeRows.lock(place.workspaceId(), place.workPlaceId());
            return attempts.claim(place, LEASE);
        });
    }

    private WorkPlaceAttemptLease placeClaim(ReviewScope.WorkPlace place) {
        return claim(places, place).orElseThrow();
    }

    private PrepareResult placePrepare(WorkPlaceAttemptLease lease) {
        return inTransaction(() -> places.prepare(lease));
    }

    private CommitResult placeCommit(WorkPlaceAttemptLease lease, Outcome outcome) {
        return inTransaction(() -> places.commit(lease, outcome));
    }

    /** The work place's fence for a workspace model, under the copy fence as the send holds it. */
    private Optional<SealedReviewRef> placeCurrent(WorkPlaceAttemptLease lease, long model, long connection) {
        return placeCurrent(lease, ModelCatalog.WORKSPACE, model, connection);
    }

    private Optional<SealedReviewRef> placeCurrent(
            WorkPlaceAttemptLease lease, ModelCatalog catalog, long model, long connection) {
        return inTransaction(() -> {
            copies.holdForCapture();
            return places.current(lease.place(), lease.attemptId(), lease.leaseEpoch(), catalog, model, connection);
        });
    }

    /**
     * Such a pass never waits, so it takes nothing while an erasure of any test holds the instance's one copy fence. This
     * thread holds that fence for a capture meanwhile: it waits for such an erasure and keeps the next one out.
     */
    private <T> T withoutErasure(Supplier<T> pass) {
        try (var _ = copies.capture()) {
            return inTransaction(pass);
        }
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> work.get()));
    }

    private Map<String, @Nullable Object> attemptRow(UUID attempt) {
        return owner.queryForMap("SELECT * FROM mentor_attempt WHERE id = ?", attempt);
    }

    private boolean current(AttemptCredential credential) {
        return Boolean.TRUE.equals(
                new TransactionTemplate(transactions).execute(status -> reviews.current(credential)));
    }

    private AttemptCredential credential(AttemptLease lease, FrozenRoute frozen) {
        return new AttemptCredential(
                lease.accountId(),
                lease.attemptId(),
                lease.leaseEpoch(),
                lease.leaseToken(),
                frozen.catalog(),
                frozen.modelId(),
                frozen.connectionId(),
                AttemptCredential.PayerKind.valueOf(frozen.payer().name()),
                frozen.workspaceId());
    }

    /** The credential of the frozen model and connection, with another payer. */
    private AttemptCredential payer(
            AttemptLease lease, AttemptCredential.PayerKind payer, @Nullable Long payerWorkspaceId) {
        return new AttemptCredential(
                lease.accountId(),
                lease.attemptId(),
                lease.leaseEpoch(),
                lease.leaseToken(),
                route.catalog(),
                route.modelId(),
                route.connectionId(),
                payer,
                payerWorkspaceId);
    }

    /** Takes away the author's consent, or the author's membership of the workspace. */
    private void revoke(String revoked, MentorReviewFixture author) {
        if (revoked.equals("consent")) {
            owner.update("UPDATE account SET ai_choice = 'NO_AI' WHERE id = ?", author.account());
        } else {
            owner.update(
                    "UPDATE membership SET left_at = now() WHERE account_id = ? AND workspace_id = ?",
                    author.account(),
                    author.workspace());
        }
    }

    private double ended(String state, String endReason, String work) {
        return registry.counter(
                        MentorMetrics.REVIEW_REQUEST_ENDED, "state", state, "end_reason", endReason, "work", work)
                .count();
    }

    private Map<String, @Nullable Object> request(AttemptLease lease) {
        return owner.queryForMap("SELECT * FROM mentor_request WHERE id = ?", lease.requestId());
    }

    private Map<String, @Nullable Object> attempt(AttemptLease lease) {
        return owner.queryForMap("SELECT * FROM mentor_attempt WHERE id = ?", lease.attemptId());
    }

    /** A transaction on the owner's connection, so its row locks hold until it ends, as another replica's would. */
    private TransactionTemplate ownerTransaction() {
        return new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));
    }
}
