package de.tum.cit.aet.hephaestus.testconfig;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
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

    @Test
    void shouldDeleteARowThatRowSecurityHidesFromTheApplication() {
        String application = PostgreSQLTestContainer.application().username();
        withFixture("""
                CREATE TABLE cleanup_fixture (id bigint PRIMARY KEY);
                ALTER TABLE cleanup_fixture ENABLE ROW LEVEL SECURITY;
                GRANT ALL ON cleanup_fixture TO %s;
                INSERT INTO cleanup_fixture VALUES (1);
                """.formatted(application), "DROP TABLE cleanup_fixture", () -> {
            assertThat(rows(applicationJdbc(), "cleanup_fixture"))
                    .as("the application role may read the table, but no policy shows it the row")
                    .isZero();

            databaseTestUtils.cleanDatabase();

            assertThat(rows(administratorJdbc(), "cleanup_fixture")).isZero();
        });
    }

    @Test
    void shouldDeleteARowThatAnAppendOnlyTriggerKeeps() {
        withFixture("""
                CREATE TABLE cleanup_fixture (id bigint PRIMARY KEY);
                CREATE FUNCTION cleanup_fixture_refuses() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN RAISE EXCEPTION 'cleanup_fixture is append-only'; END $$;
                CREATE TRIGGER cleanup_fixture_refuses BEFORE DELETE ON cleanup_fixture
                    FOR EACH ROW EXECUTE FUNCTION cleanup_fixture_refuses();
                INSERT INTO cleanup_fixture VALUES (1);
                """, "DROP TABLE cleanup_fixture; DROP FUNCTION cleanup_fixture_refuses()", () -> {
            databaseTestUtils.cleanDatabase();

            assertThat(rows(administratorJdbc(), "cleanup_fixture")).isZero();
        });
    }

    /** The cleanup deletes in the order of the names, so it meets the parent first. */
    @Test
    void shouldDeleteAParentWhoseChildStillReferencesIt() {
        withFixture("""
                CREATE TABLE cleanup_fixture_1_parent (id bigint PRIMARY KEY);
                CREATE TABLE cleanup_fixture_2_child
                    (parent_id bigint NOT NULL REFERENCES cleanup_fixture_1_parent);
                INSERT INTO cleanup_fixture_1_parent VALUES (1);
                INSERT INTO cleanup_fixture_2_child VALUES (1);
                """, "DROP TABLE cleanup_fixture_2_child, cleanup_fixture_1_parent", () -> {
            databaseTestUtils.cleanDatabase();

            assertThat(rows(administratorJdbc(), "cleanup_fixture_1_parent")).isZero();
            assertThat(rows(administratorJdbc(), "cleanup_fixture_2_child")).isZero();
        });
    }

    /** Such a trigger also fires in the replica role of the cleanup. It could keep a row without an error. */
    @Test
    void shouldFindNoTriggerThatStillActsOnTheDeletesOfTheCleanup() {
        assertThat(administratorJdbc().queryForList("""
                        SELECT tgrelid::regclass || '.' || tgname FROM pg_catalog.pg_trigger
                        WHERE tgenabled IN ('A', 'R') AND tgtype & 8 <> 0
                          -- One only notes the row that went, and the commit removes the notes. The other takes one more row along.
                          AND tgfoid NOT IN ('item_stale()'::regprocedure, 'git_repository_goes_with_its_tool()'::regprocedure)
                        """, String.class))
                .as("DELETE triggers with ENABLE ALWAYS or ENABLE REPLICA; TestDatabaseEraser must handle their tables")
                .isEmpty();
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
    void shouldCleanWhileAReaderKeepsItsTransactionOpen() {
        withFixture(
                """
                CREATE TABLE cleanup_fixture (id bigint PRIMARY KEY);
                GRANT SELECT ON cleanup_fixture TO %s;
                INSERT INTO cleanup_fixture VALUES (1);
                """.formatted(PostgreSQLTestContainer.application().username()), "DROP TABLE cleanup_fixture", () -> {
                    try (Connection reader = connect();
                            Statement statement = reader.createStatement()) {
                        reader.setAutoCommit(false);
                        statement.execute("SELECT 1 FROM cleanup_fixture");

                        databaseTestUtils.cleanDatabase();

                        assertThat(rows(administratorJdbc(), "cleanup_fixture")).isZero();
                    } catch (SQLException failure) {
                        throw new AssertionError(failure);
                    }
                });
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

    private static void withFixture(String create, String drop, Runnable test) {
        JdbcTemplate administrator = administratorJdbc();
        administrator.execute(create);
        try {
            test.run();
        } finally {
            administrator.execute(drop);
        }
    }

    private static long rows(JdbcTemplate jdbc, String table) {
        return requireNonNull(jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class));
    }

    private static JdbcTemplate administratorJdbc() {
        return jdbc(PostgreSQLTestContainer.administrator());
    }

    private static JdbcTemplate applicationJdbc() {
        return jdbc(PostgreSQLTestContainer.application());
    }

    private static JdbcTemplate jdbc(PostgreSQLTestContainer.TestDatabase database) {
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
