package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The team redaction lock orders every redaction of team text: one holder at a time, until its transaction ends. A
 * user-facing request that can reach a redaction, such as a member leaving, waits only as long as its lock_timeout,
 * then gets SQLSTATE 55P03 and retries; a workspace purge holds the lock until it commits.
 */
@Tag("database")
class TeamRedactionLockDatabaseTest {

    @Test
    void shouldLetALeavingMemberRetryWhileAPurgeHoldsTheLockAndSucceedAfterThePurge() throws Exception {
        TestDatabase database = PracticeMigrationFixture.migratedDatabase("prod");
        try (var purge = session(database);
                var leave = session(database)) {
            take(purge);

            // The leave writes first, then reaches a redaction: its whole transaction must roll back.
            execute(leave, "SET LOCAL lock_timeout = '200ms'");
            execute(leave, "CREATE TEMP TABLE left_member (id int)");
            assertThatThrownBy(() -> take(leave))
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            refused -> assertThat(refused.getSQLState()).isEqualTo("55P03"));
            assertThatThrownBy(() -> execute(leave, "SELECT 1"))
                    .as("the refused leave's whole transaction is aborted")
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            aborted -> assertThat(aborted.getSQLState()).isEqualTo("25P02"));
            leave.rollback();
            assertThat(exists(leave, "SELECT to_regclass('pg_temp.left_member') IS NOT NULL"))
                    .as("nothing of the refused leave applied")
                    .isFalse();

            purge.commit();
            execute(leave, "SET LOCAL lock_timeout = '200ms'");
            take(leave);
            leave.commit();
        }
    }

    @Test
    void shouldLetALeavingMemberThatWaitsLongerSucceedOnceThePurgeCommits() throws Exception {
        TestDatabase database = PracticeMigrationFixture.migratedDatabase("prod");
        try (var purge = session(database);
                var leave = session(database);
                var observer =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
            take(purge);
            execute(leave, "SET LOCAL lock_timeout = '10s'");
            long leaveSession = number(leave, "SELECT pg_backend_pid()");
            var waiting = CompletableFuture.runAsync(() -> {
                try {
                    take(leave);
                } catch (SQLException failed) {
                    throw new IllegalStateException(failed);
                }
            });

            // The observer runs outside a transaction, so each read sees the sessions as they are now.
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> number(
                                    observer,
                                    "SELECT count(*) FROM pg_stat_activity WHERE pid = " + leaveSession
                                            + " AND wait_event_type = 'Lock' AND wait_event = 'advisory'")
                            == 1);
            assertThat(waiting).isNotDone();
            purge.commit();

            waiting.get(10, TimeUnit.SECONDS);
            leave.commit();
        }
    }

    @Test
    void shouldStateTheRuleThatEveryTakerFollows() throws Exception {
        TestDatabase database = PracticeMigrationFixture.migratedDatabase("prod");

        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT obj_description('public.lock_team_redaction()'::regprocedure, 'pg_proc')"))
                .singleElement()
                .asString()
                .contains("every version and result lock it needs before its first redaction")
                .contains("before its first team message or team guidance revision lock")
                .contains("only when a message or a revision with text rests on what is going")
                .contains("during a workspace purge, other redacting requests may get 55P03 and retry")
                .contains("message-tombstone")
                .contains("Nothing takes it yet")
                .contains("55P03");
    }

    private static Connection session(TestDatabase database) throws SQLException {
        var session = DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
        session.setAutoCommit(false);
        return session;
    }

    private static void take(Connection session) throws SQLException {
        execute(session, "SELECT public.lock_team_redaction()");
    }

    private static long number(Connection session, String sql) throws SQLException {
        try (var statement = session.createStatement();
                var result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        }
    }

    private static boolean exists(Connection session, String sql) throws SQLException {
        try (var statement = session.createStatement();
                var result = statement.executeQuery(sql)) {
            result.next();
            return result.getBoolean(1);
        }
    }

    private static void execute(Connection session, String sql) throws SQLException {
        try (var statement = session.createStatement()) {
            statement.execute(sql);
        }
    }
}
