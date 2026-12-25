package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LoggedEvents;
import de.tum.cit.aet.hephaestus.testconfig.LoginProviderRows;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The erasure of a person's part in a project team takes the workspace rows before any row of the workspace. A step
 * that meets a lock that another transaction keeps, such as a workspace purge, ends its pass without failing the
 * request. The rows are written with SQL, because nothing writes them yet.
 */
class TeamErasureLockIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private MeterRegistry meters;

    /** The stores of a team, the membership and the account. */
    private PersonDataService personData;

    /** The same erasure, whose passes give up on a held lock sooner. */
    private PersonDataService impatient;

    private long workspace;
    private long student;

    @BeforeEach
    void setUp() {
        personData = erasure().build();
        impatient = erasure().lockLimit(Duration.ofMillis(500)).build();
        databaseTestUtils.cleanDatabase();
        var scenario = data.scenario();
        Workspace course = scenario.workspace();
        workspace = Objects.requireNonNull(course.getId());
        student = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspace);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace,
                team,
                student);
        String registrationId = "team-lock-" + UUID.randomUUID();
        LoginProviderRows.insertDisabled(jdbc, registrationId);
        jdbc.update("""
            INSERT INTO project_team_placement(id, workspace_id, team_id, provider_registration_id, identifier,
                                                applied_at, applied_account_id)
            VALUES (gen_random_uuid(), ?, ?, ?, 'sample-001', now(), ?)
            """, workspace, team, registrationId, student);
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                workspace,
                team));
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days')",
                version,
                workspace,
                item,
                student);
        UUID decision = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, version_id, practice_id, problem_identity,"
                        + " root_id, state, note, decided_by, decided_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'p', ?, 'OPEN', 'We keep it', ?, now())",
                decision,
                workspace,
                team,
                version,
                Objects.requireNonNull(scenario.practice().getId()),
                decision,
                student);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "team_item_version",
                "project_team_member",
                "project_team_placement",
                "team_decision",
                "membership"
            })
    void shouldReportABusyWorkspaceRowAndEraseOnceItIsFree(String name) throws Exception {
        PersonDataContributor store = store(name);
        var person = new PersonScope(student, List.of(), List.of());
        var purge = HeldTransaction.holdIn(transactions, jdbc, this::lockWorkspace);
        var erasing = CompletableFuture.supplyAsync(() -> erase(store, person), Thread::startVirtualThread);

        purge.commitAfter(
                erasing,
                () -> assertThatThrownBy(() -> erasing.get(20, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .satisfies(TeamErasureLockIntegrationTest::isALockTimeout));

        assertThat(erase(store, person)).isEqualTo(1L);
    }

    /** A purge holds rows that earlier stores write, not only the workspace row. */
    @Test
    void shouldLeaveAStoresLockTimeoutToALaterPassWithoutAFailure() throws Exception {
        UUID request = admitErasure();
        ErasureFixtures.pastTheOpenWrites(jdbc, request);
        double deferrals = deferrals();
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList(
                        "SELECT account_id FROM membership WHERE workspace_id = ? AND account_id = ? FOR UPDATE",
                        workspace,
                        student));
        var deferred = LoggedEvents.during(PersonDataService.class, "person_data.erasure.deferred", () -> {
            var pass = CompletableFuture.runAsync(() -> impatient.run(request), Thread::startVirtualThread);
            holder.commitAfter(pass, () -> assertThat(pass).succeedsWithin(Duration.ofSeconds(30)));
        });

        assertWaiting(request);
        assertThat(deferrals()).isGreaterThan(deferrals);
        assertThat(deferred)
                .singleElement()
                .satisfies(event -> assertThat(event).containsEntry("person_data.store", "membership"));
        ErasureFixtures.run(personData, request);
        assertThat(requests.findById(request).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** A lock timeout outside every store's call names no store: the request itself was busy. */
    @Test
    void shouldNameNoStoreWhenTheRequestItselfIsBusy() throws Exception {
        UUID request = admitErasure();
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM person_data_request WHERE id = ? FOR UPDATE", request));

        var deferred = LoggedEvents.during(PersonDataService.class, "person_data.erasure.deferred", () -> {
            var pass = CompletableFuture.runAsync(() -> impatient.run(request), Thread::startVirtualThread);
            holder.commitAfter(pass, () -> assertThat(pass).succeedsWithin(Duration.ofSeconds(30)));
        });

        assertWaiting(request);
        assertThat(deferred)
                .singleElement()
                .satisfies(event -> assertThat(event)
                        .containsEntry("person_data.request.id", request)
                        .doesNotContainKey("person_data.store"));
        ErasureFixtures.run(personData, request);
        assertThat(requests.findById(request).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /**
     * A provider connection holds the workspace row and then takes the copy fence, which the erasure pass holds.
     * PostgreSQL sees no cycle, so only a pass that gives up on the row lets both finish.
     */
    @Test
    void shouldEndThePassWithoutAFailureWhenTheRowsHolderWaitsForTheCopyFence() throws Exception {
        UUID request = admitErasure();
        ErasureFixtures.pastTheOpenWrites(jdbc, request);
        var locked = new CountDownLatch(1);
        var takeFence = new CountDownLatch(1);
        var holderPid = new AtomicInteger();
        var holder = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> {
                    lockWorkspace();
                    holderPid.set(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    locked.countDown();
                    await(takeFence);
                    copies.holdForCapture();
                }),
                Thread::startVirtualThread);
        await(locked);
        var pass = CompletableFuture.runAsync(() -> impatient.run(request), Thread::startVirtualThread);
        Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> blocksAnother(holderPid.get()));
        takeFence.countDown();

        holder.get(30, TimeUnit.SECONDS);
        pass.get(30, TimeUnit.SECONDS);

        assertWaiting(request);
        ErasureFixtures.run(personData, request);
        assertThat(requests.findById(request).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private TestErasure erasure() {
        return TestErasure.of(beans)
                .only(
                        "team_item_version",
                        "project_team_member",
                        "project_team_placement",
                        "team_decision",
                        "membership",
                        "account");
    }

    private static void isALockTimeout(Throwable failure) {
        assertThat(failure)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        cause -> assertThat(cause.getSQLState()).isEqualTo("55P03"));
    }

    private PersonDataContributor store(String name) {
        return catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(contributor -> contributor.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /** One erasure step in its own transaction, with a short lock bound so a held lock fails it soon. */
    private Long erase(PersonDataContributor store, PersonScope person) {
        return transactions.execute(status -> {
            jdbc.execute("SET LOCAL lock_timeout = '200ms'");
            return store.erase(store.select(person), person);
        });
    }

    private double deferrals() {
        return meters.counter(CoreMetrics.PERSON_DATA_ERASURE_DEFERRALS).count();
    }

    private void assertWaiting(UUID request) {
        var waiting = requests.findById(request).orElseThrow();
        assertThat(waiting.getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(waiting.getFailureCode()).isNull();
    }

    private void lockWorkspace() {
        jdbc.queryForList("SELECT id FROM workspace WHERE id = ? FOR UPDATE", workspace);
    }

    private boolean blocksAnother(int pid) {
        jdbc.execute("SELECT pg_stat_clear_snapshot()");
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                Boolean.class,
                pid));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private UUID admitErasure() {
        var administrator = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID id = personData
                .preview(administratorId, student, List.of())
                .request()
                .getId();
        personData.requestErasure(id, administratorId, true, false);
        return id;
    }
}
