package de.tum.cit.aet.hephaestus.mentor.practices.advice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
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
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Team guidance redactions take the team redaction lock in the one order (TEAM-GUIDANCE § 6 v2): every version and
 * result lock before the first redaction, the lock before the first revision lock, and only when a revision with text
 * rests on what is going. Each race runs in two database sessions.
 */
class TeamGuidanceLockOrderIntegrationTest extends BaseIntegrationTest {

    private static final String KEY = "hashtextextended('team-redaction', 0)";

    @Autowired
    private DataSource dataSource;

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
    private PersonDataService personData;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long student;
    private UUID team;
    private long board;
    private long item;
    private UUID advice;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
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

        try (var ender = session();
                var other = session()) {
            end(ender, bare);
            assertThat(free(other))
                    .as("an end that redacts nothing takes no lock")
                    .isTrue();

            end(ender, cited);
            assertThat(free(other)).as("an end that redacts takes the lock").isFalse();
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
            var waiting = CompletableFuture.runAsync(() -> run(() -> end(b, second)));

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
            var purge = CompletableFuture.runAsync(() -> lifecycle.purgeWorkspace(course.getWorkspaceSlug()));

            // The purge waits for the version row, before it locks a result or takes the redaction lock.
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> number(
                                    observer,
                                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                            + " AND wait_event IN ('transactionid', 'tuple')"
                                            + " AND query LIKE '%team_item_version%FOR UPDATE%'")
                            == 1);
            assertThat(number(
                            observer,
                            "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                    + " AND wait_event = 'advisory'"))
                    .isZero();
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

        try (var deleter = session();
                var other = session()) {
            execute(deleter, "DELETE FROM result WHERE id = '" + result + "'");
            assertThat(free(other))
                    .as("a result delete that redacts takes the lock")
                    .isFalse();
            deleter.rollback();

            execute(deleter, "DELETE FROM team_item_version WHERE id = '" + version + "'");
            assertThat(free(other))
                    .as("a version delete that redacts takes the lock")
                    .isFalse();
            deleter.rollback();
        }
        assertThat(text(revision)).isEqualTo(TeamStorageData.GUIDANCE);
    }

    @Test
    void shouldRefuseAPurgeThatMeetsAHeldLockAndApplyNothingOfIt() throws Exception {
        sourced(teams.version(course, board, student));

        try (var holder = session()) {
            number(holder, "SELECT 1 FROM (SELECT public.lock_team_redaction()) taken");
            assertThatThrownBy(() -> lifecycle.purgeWorkspace(course.getWorkspaceSlug()))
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
            var purge = CompletableFuture.runAsync(() -> lifecycle.purgeWorkspace(course.getWorkspaceSlug()));
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> number(
                                    observer,
                                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                            + " AND query LIKE '%FROM result%FOR UPDATE%'")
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
    void shouldEndTheErasurePassAtThePoolBoundAndRemoveTheTextInALaterPass() throws Exception {
        UUID revision = sourced(teams.version(course, board, student));
        UUID request = admitErasure();

        List<Map<String, Object>> deferred;
        try (var holder = session()) {
            number(holder, "SELECT 1 FROM (SELECT public.lock_team_redaction()) taken");
            // The pool's lock bound is 10 s: the pass gives up on the lock, and the holder never ends during it.
            deferred = LoggedEvents.during(
                    PersonDataService.class,
                    "person_data.erasure.deferred",
                    () -> assertThat(CompletableFuture.runAsync(() -> personData.run(request)))
                            .succeedsWithin(Duration.ofSeconds(30)));
            assertThat(text(revision)).as("the step applied nothing").isEqualTo(TeamStorageData.GUIDANCE);
            holder.rollback();
        }

        assertThat(deferred)
                .singleElement()
                .satisfies(event -> assertThat(event).containsEntry("person_data.store", "team_advice_revision"));
        assertThat(jdbc.queryForMap("SELECT state, failure_code FROM person_data_request WHERE id = ?", request))
                .containsEntry("state", "ERASING")
                .containsEntry("failure_code", null);
        personData.run(request);
        assertThat(jdbc.queryForObject("SELECT state FROM person_data_request WHERE id = ?", String.class, request))
                .isEqualTo("COMPLETE");
        assertThat(text(revision)).isNull();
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

    /** Whether another session could take the lock now; a taken probe lock ends with that session's rollback. */
    private boolean free(Connection other) throws SQLException {
        boolean taken = number(other, "SELECT CASE WHEN pg_try_advisory_xact_lock(" + KEY + ") THEN 1 ELSE 0 END") == 1;
        other.rollback();
        return taken;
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
