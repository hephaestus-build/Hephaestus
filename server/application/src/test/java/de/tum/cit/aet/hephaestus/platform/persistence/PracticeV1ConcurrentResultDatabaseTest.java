package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class PracticeV1ConcurrentResultDatabaseTest {
    @ParameterizedTest
    @ValueSource(ints = {Connection.TRANSACTION_READ_COMMITTED, Connection.TRANSACTION_REPEATABLE_READ})
    void shouldPreventConcurrentDeletionOfTheLastTwoProblems(int isolation) throws Exception {
        var database = NativePracticeFixture.resultParent("prod");
        PracticeMigrationFixture.execute(
                database,
                "BEGIN; " + NativePracticeFixture.insertResult("NOT_MET", "NULL") + ";"
                        + NativePracticeFixture.insertProblem(
                                "00000000-0000-0000-0000-000000978031", 0, "CRITICAL", "{}", "first")
                        + NativePracticeFixture.insertProblem(
                                "00000000-0000-0000-0000-000000978032", 1, "MINOR", "{}", "second")
                        + "COMMIT;");
        var secondSnapshot = new CountDownLatch(1);
        try (var first = DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var executor = Executors.newSingleThreadExecutor()) {
            first.setAutoCommit(false);
            first.setTransactionIsolation(isolation);
            try (var statement = first.createStatement()) {
                statement.execute("SET LOCAL statement_timeout='5s'");
                statement.execute("DELETE FROM sighting WHERE problem_id='00000000-0000-0000-0000-000000978031'");
            }
            var second = executor.submit(() -> {
                try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
                    connection.setAutoCommit(false);
                    connection.setTransactionIsolation(isolation);
                    try (var statement = connection.createStatement()) {
                        statement.execute("SET LOCAL statement_timeout='5s'");
                        try (var rows = statement.executeQuery("SELECT count(*) FROM sighting WHERE"
                                + " result_id='00000000-0000-0000-0000-000000978021'")) {
                            assertThat(rows.next()).isTrue();
                            assertThat(rows.getInt(1)).isEqualTo(2);
                        }
                        secondSnapshot.countDown();
                        statement.execute(
                                "DELETE FROM sighting WHERE problem_id='00000000-0000-0000-0000-000000978032'");
                        return commit(connection);
                    } catch (SQLException exception) {
                        connection.rollback();
                        return Objects.requireNonNull(exception.getSQLState());
                    }
                }
            });
            assertThat(secondSnapshot.await(5, TimeUnit.SECONDS)).isTrue();
            // Either transaction can reach its commit first. Only one of them may delete its row.
            var outcomes = List.of(commit(first), second.get(10, TimeUnit.SECONDS));
            assertThat(outcomes).containsOnlyOnce("committed");
            assertThat(outcomes).containsAnyOf("23514", "40001");
        }
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT count(*)::text FROM sighting WHERE result_id='00000000-0000-0000-0000-000000978021'"))
                .containsExactly("1");
    }

    private static String commit(Connection connection) throws SQLException {
        try {
            connection.commit();
            return "committed";
        } catch (SQLException exception) {
            connection.rollback();
            return Objects.requireNonNull(exception.getSQLState());
        }
    }
}
