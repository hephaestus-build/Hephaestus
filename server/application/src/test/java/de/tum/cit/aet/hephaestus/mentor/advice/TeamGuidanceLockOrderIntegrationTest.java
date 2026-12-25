package de.tum.cit.aet.hephaestus.mentor.advice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.LoggedEvents;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Team guidance redactions take the team redaction lock in the one order (TEAM-GUIDANCE § 6 v2): every version and
 * result lock before the first redaction, the lock before the first revision lock, and only when a revision with text
 * rests on what is going. Each race runs in two database sessions.
 *
 * <p>The instance has the lock once, and other tests take it for a moment. So a test here asks about its own sessions,
 * and none holds the lock for as long as another session waits for one ({@code lock_timeout}).
 */
class TeamGuidanceLockOrderIntegrationTest extends BaseIntegrationTest {

    private static final String KEY = "hashtextextended('team-redaction', 0)";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ApplicationContext beans;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long student;
    private UUID team;
    private long board;
    private long item;
    private UUID advice;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        course = scenario.workspace();
        student = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        team = teams.team(course, student);
        board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        advice = teams.advice(
                course, team, Objects.requireNonNull(scenario.practice().getId()));
    }

    @Test
    void shouldTakeTheLockOnlyWhenGuidanceWithTextRestsOnTheEndedVersion() throws Exception {
        UUID bare = teams.version(course, board, student);
        UUID cited = teams.version(course, board, student);
        UUID revision = sourced(cited);

        try (var ender = session()) {
            end(ender, bare);
            assertThat(holdsTheLock(ender))
                    .as("an end that redacts nothing takes no lock")
                    .isFalse();

            end(ender, cited);
            assertThat(holdsTheLock(ender))
                    .as("an end that redacts takes the lock")
                    .isTrue();
            ender.commit();
        }
        assertThat(text(revision)).isNull();
    }

    @Test
    void shouldMakeASecondRedactionOfASharedRevisionWaitForTheLock() throws Exception {
        UUID first = teams.version(course, board, student);
        UUID second = teams.version(course, board, student);
        UUID shared = teams.revision(course, team, advice);
        teams.source(course, team, shared, observed(first), null, first);
        teams.source(course, team, shared, observed(second), null, second);

        try (var a = session();
                var b = session();
                var observer = dataSource.getConnection()) {
            end(a, first);
            long bSession = number(b, "SELECT pg_backend_pid()");
            var waiting = CompletableFuture.runAsync(() -> run(() -> end(b, second)), Thread::startVirtualThread);

            awaitWaiting(observer, bSession, "advisory");
            assertThat(waiting).isNotDone();
            a.commit();
            waiting.get(10, TimeUnit.SECONDS);
            b.commit();
        }
        assertThat(text(shared)).isNull();
    }

    @Test
    void shouldLetAPurgeWaitAtTheVersionsBeforeItTakesTheLock() throws Exception {
        UUID ended = teams.version(course, board, student);
        UUID revision = sourced(ended);

        try (var expiry = session();
                var observer = dataSource.getConnection()) {
            // A job that ends a version holds it, and its redaction holds the lock.
            end(expiry, ended);
            assertThat(text(revision)).as("not committed yet").isNotNull();
            var purge = CompletableFuture.runAsync(
                    () -> lifecycle.purgeWorkspace(course.getWorkspaceSlug()), Thread::startVirtualThread);

            // The purge waits for the version row, before it locks a result or takes the redaction lock.
            long ending = number(expiry, "SELECT pg_backend_pid()");
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> number(
                                    observer,
                                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                            + " AND wait_event IN ('transactionid', 'tuple')"
                                            + " AND query LIKE '%team_item_version%FOR UPDATE%'"
                                            + " AND " + ending + " = ANY(pg_blocking_pids(pid))")
                            == 1);
            expiry.commit();
            purge.get(30, TimeUnit.SECONDS);
        }
        assertThat(number(jdbc, "SELECT count(*) FROM team_advice WHERE id = '" + advice + "'"))
                .isZero();
    }

    @Test
    void shouldTakeTheLockWhenADeletedObservationOrADeletedVersionRedacts() throws Exception {
        UUID version = teams.version(course, board, student);
        UUID result = observed(version);
        UUID revision = teams.revision(course, team, advice);
        teams.source(course, team, revision, result, null, version);

        try (var deleter = session()) {
            execute(deleter, "DELETE FROM result WHERE id = '" + result + "'");
            assertThat(holdsTheLock(deleter))
                    .as("a result delete that redacts takes the lock")
                    .isTrue();
            deleter.rollback();

            execute(deleter, "DELETE FROM team_item_version WHERE id = '" + version + "'");
            assertThat(holdsTheLock(deleter))
                    .as("a version delete that redacts takes the lock")
                    .isTrue();
            deleter.rollback();
        }
        assertThat(text(revision)).isEqualTo(TeamStorageData.GUIDANCE);
    }

    @Test
    void shouldRefuseAPurgeThatMeetsAHeldLockAndApplyNothingOfIt() throws Exception {
        sourced(teams.version(course, board, student));

        try (var holder = session()) {
            number(holder, "SELECT 1 FROM (SELECT public.lock_team_redaction()) taken");
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                        // The holder never releases, so a shorter limit only ends the same wait sooner.
                        jdbc.execute("SET LOCAL lock_timeout = '200ms'");
                        lifecycle.purgeWorkspace(course.getWorkspaceSlug());
                    }))
                    .isInstanceOf(ConcurrencyFailureException.class);
            holder.rollback();
        }
        assertThat(number(jdbc, "SELECT count(*) FROM team_advice WHERE id = '" + advice + "'"))
                .as("nothing of the refused purge applied")
                .isOne();
    }

    @Test
    void shouldHoldTheVersionsWhileThePurgeWaitsForAResult() throws Exception {
        UUID version = teams.version(course, board, student);
        UUID result = observed(version);
        UUID revision = teams.revision(course, team, advice);
        teams.source(course, team, revision, result, null, version);

        try (var blocker = session();
                var observer = dataSource.getConnection()) {
            execute(blocker, "SELECT 1 FROM result WHERE id = '" + result + "' FOR UPDATE");
            var purge = CompletableFuture.runAsync(
                    () -> lifecycle.purgeWorkspace(course.getWorkspaceSlug()), Thread::startVirtualThread);
            long blocking = number(blocker, "SELECT pg_backend_pid()");
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> number(
                                    observer,
                                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                            + " AND query LIKE '%FROM result%FOR UPDATE%'"
                                            + " AND " + blocking + " = ANY(pg_blocking_pids(pid))")
                            == 1);
            observer.setAutoCommit(false);
            assertThatThrownBy(() -> execute(
                            observer, "SELECT 1 FROM team_item_version WHERE id = '" + version + "' FOR UPDATE NOWAIT"))
                    .as("the purge holds the versions before it waits for the results")
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            held -> assertThat(held.getSQLState()).isEqualTo("55P03"));
            observer.rollback();
            observer.setAutoCommit(true);
            blocker.rollback();
            purge.get(30, TimeUnit.SECONDS);
        }
    }

    @Test
    void shouldEndTheErasurePassAtTheLockBoundAndRemoveTheTextInALaterPass() throws Exception {
        UUID revision = sourced(teams.version(course, board, student));
        // A pass with this store alone, and a shorter bound than the redactions of other tests that wait for the lock.
        var patient = TestErasure.of(beans).only("team_advice_revision").build();
        var impatient = TestErasure.of(beans)
                .only("team_advice_revision")
                .lockLimit(Duration.ofMillis(300))
                .build();
        UUID request = admitErasure(patient);
        ErasureFixtures.pastTheOpenWrites(jdbc, request);

        List<Map<String, Object>> deferred;
        try (var holder = session()) {
            number(holder, "SELECT 1 FROM (SELECT public.lock_team_redaction()) taken");
            // The holder never ends during the pass, so only the bound ends its wait.
            deferred = LoggedEvents.during(
                    PersonDataService.class,
                    "person_data.erasure.deferred",
                    () -> assertThat(CompletableFuture.runAsync(
                                    () -> impatient.run(request), Thread::startVirtualThread))
                            .succeedsWithin(Duration.ofSeconds(30)));
            holder.rollback();
        }

        assertThat(text(revision)).as("the step applied nothing").isEqualTo(TeamStorageData.GUIDANCE);
        assertThat(deferred)
                .filteredOn(event -> request.equals(event.get("person_data.request.id")))
                .singleElement()
                .satisfies(event -> assertThat(event).containsEntry("person_data.store", "team_advice_revision"));
        assertThat(jdbc.queryForMap("SELECT state, failure_code FROM person_data_request WHERE id = ?", request))
                .containsEntry("state", "ERASING")
                .containsEntry("failure_code", null);
        patient.run(request);
        assertThat(jdbc.queryForObject("SELECT state FROM person_data_request WHERE id = ?", String.class, request))
                .isEqualTo("COMPLETE");
        assertThat(text(revision)).isNull();
    }

    private UUID admitErasure(PersonDataService personData) {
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

    private static void execute(Connection session, String sql) throws SQLException {
        try (var statement = session.createStatement()) {
            statement.execute(sql);
        }
    }

    private UUID sourced(UUID version) {
        UUID revision = teams.revision(course, team, advice);
        teams.source(course, team, revision, observed(version), null, version);
        return revision;
    }

    private UUID observed(UUID version) {
        UUID result = teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        teams.link(course, result, team);
        return result;
    }

    private void end(Connection session, UUID version) throws SQLException {
        try (var statement =
                session.prepareStatement("UPDATE team_item_version SET state = 'EXPIRED', title = NULL WHERE id = ?")) {
            statement.setObject(1, version);
            statement.executeUpdate();
        }
    }

    /** Whether the session's own transaction holds the lock. Other tests take the same lock for their redactions. */
    private static boolean holdsTheLock(Connection session) throws SQLException {
        try (var statement = session.createStatement();
                var result = statement.executeQuery("SELECT EXISTS (SELECT FROM pg_locks WHERE pid = pg_backend_pid()"
                        + " AND locktype = 'advisory' AND objsubid = 1 AND mode = 'ExclusiveLock' AND granted"
                        + " AND (classid::bigint << 32) + objid::bigint = " + KEY + ")")) {
            result.next();
            return result.getBoolean(1);
        }
    }

    private void awaitWaiting(Connection observer, long session, String waitEvent) {
        await().atMost(Duration.ofSeconds(10))
                .until(() -> number(
                                observer,
                                "SELECT count(*) FROM pg_stat_activity WHERE pid = " + session
                                        + " AND wait_event_type = 'Lock' AND wait_event = '" + waitEvent + "'")
                        == 1);
    }

    private Connection session() throws SQLException {
        var session = dataSource.getConnection();
        session.setAutoCommit(false);
        return session;
    }

    private static long number(Connection session, String sql) throws SQLException {
        try (var statement = session.createStatement();
                var result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        }
    }

    private static long number(JdbcTemplate jdbc, String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }

    private @Nullable String text(UUID revision) {
        return jdbc.query(
                "SELECT text FROM team_advice_revision WHERE id = ?",
                rs -> rs.next() ? rs.getString(1) : null,
                revision);
    }

    private interface SqlRun {
        void run() throws SQLException;
    }

    private static void run(SqlRun work) {
        try {
            work.run();
        } catch (SQLException failed) {
            throw new IllegalStateException(failed);
        }
    }
}
