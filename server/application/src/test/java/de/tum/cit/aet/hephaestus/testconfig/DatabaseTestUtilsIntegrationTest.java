package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.platform.persistence.RowSweepAdmissionKey;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class DatabaseTestUtilsIntegrationTest extends BaseIntegrationTest {

    /**
     * Rows that TRUNCATE would remove, but that a plain DELETE of the application role would leave or refuse: no policy
     * shows them, a trigger refuses the delete, and a child row references its parent.
     */
    @Test
    void shouldEmptyATableWhoseRowsNoPolicyShowsAndNoTriggerLetsGo() {
        JdbcTemplate administrator = administratorJdbc();
        administrator.execute("""
                CREATE TABLE cleanup_fixture (id bigint PRIMARY KEY);
                CREATE TABLE cleanup_fixture_child (parent_id bigint NOT NULL REFERENCES cleanup_fixture);
                ALTER TABLE cleanup_fixture ENABLE ROW LEVEL SECURITY;
                CREATE FUNCTION cleanup_fixture_refuses() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN RAISE EXCEPTION 'cleanup_fixture is append-only'; END $$;
                CREATE TRIGGER cleanup_fixture_refuses BEFORE DELETE ON cleanup_fixture
                    FOR EACH ROW EXECUTE FUNCTION cleanup_fixture_refuses();
                INSERT INTO cleanup_fixture VALUES (1);
                INSERT INTO cleanup_fixture_child VALUES (1);
                """);
        try {
            databaseTestUtils.cleanDatabase();

            assertThat(administrator.queryForObject("SELECT count(*) FROM cleanup_fixture", Long.class))
                    .isZero();
            assertThat(administrator.queryForObject("SELECT count(*) FROM cleanup_fixture_child", Long.class))
                    .isZero();
        } finally {
            administrator.execute(
                    "DROP TABLE cleanup_fixture_child, cleanup_fixture; DROP FUNCTION cleanup_fixture_refuses()");
        }
    }

    @Test
    void shouldKeepTheSweepKeyAndDeleteTheFixtureSecrets() {
        JdbcTemplate administrator = administratorJdbc();
        administrator.execute("INSERT INTO system_secret (name, sealed_value) VALUES ('cleanup-fixture', '')");

        databaseTestUtils.cleanDatabase();

        assertThat(administrator.queryForList("SELECT name FROM system_secret", String.class))
                .containsExactly(RowSweepAdmissionKey.NAME);
    }

    @Test
    void shouldCleanWhileAReaderKeepsItsTransactionOpen() throws SQLException {
        try (Connection reader = connect();
                Statement statement = reader.createStatement()) {
            reader.setAutoCommit(false);
            statement.execute("SELECT 1 FROM conversation_turn LIMIT 0");

            assertThatCode(databaseTestUtils::cleanDatabase).doesNotThrowAnyException();
        }
    }

    @Test
    void shouldCleanWithoutADeadlockWhenAWriterLocksTwoTablesInTheOppositeOrder()
            throws SQLException, InterruptedException, ExecutionException, TimeoutException {
        cleanBesideATransaction("conversation_turn", "SELECT 1 FROM conversation_turn LIMIT 0 FOR UPDATE");
    }

    @Test
    void shouldCleanWithoutADeadlockWhenAWriterHoldsASystemSecretRow()
            throws SQLException, InterruptedException, ExecutionException, TimeoutException {
        try (Connection connection = connect();
                Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO system_secret (name, sealed_value) VALUES ('cleanup-fixture', '')");
        }

        cleanBesideATransaction(
                "system_secret", "SELECT 1 FROM system_secret WHERE name = 'cleanup-fixture' FOR UPDATE");
    }

    /**
     * Another transaction takes its first lock, the cleanup starts, and the transaction then locks
     * {@code conversation}. A cleanup that waited for the first lock while it held {@code conversation} would close a
     * cycle here.
     */
    private void cleanBesideATransaction(String heldTable, String firstStatement)
            throws SQLException, InterruptedException, ExecutionException, TimeoutException {
        long refusedBefore = refusals(heldTable);
        try (Connection other = connect();
                Statement statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.execute(firstStatement);

            CompletableFuture<Void> cleanup = CompletableFuture.runAsync(databaseTestUtils::cleanDatabase);
            // PostgreSQL logs this refusal only for a lock request that does not queue. The line thus proves, on a
            // runner of any speed, that the cleanup reached the held table and did not wait for it.
            await().atMost(Duration.ofSeconds(20)).until(() -> cleanup.isDone() || refusals(heldTable) > refusedBefore);
            assertThat(cleanup)
                    .as("the cleanup refuses to wait for %s", heldTable)
                    .isNotDone();
            statement.execute("SELECT 1 FROM conversation LIMIT 0 FOR UPDATE");
            other.commit();

            cleanup.get(1, TimeUnit.MINUTES);
        }
    }

    private static JdbcTemplate administratorJdbc() {
        var database = PostgreSQLTestContainer.administrator();
        return new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    private static Connection connect() throws SQLException {
        var database = PostgreSQLTestContainer.application();
        return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
    }

    private static long refusals(String table) {
        return Pattern.compile(Pattern.quote("could not obtain lock on relation \"" + table + "\""))
                .matcher(PostgreSQLTestContainer.getLogs())
                .results()
                .count();
    }
}
