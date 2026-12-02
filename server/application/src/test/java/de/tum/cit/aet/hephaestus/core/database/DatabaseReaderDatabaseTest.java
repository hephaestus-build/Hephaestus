package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.containers.Container.ExecResult;

/**
 * The read-only login of the chart's {@code files/database-reader.sql}: it reads the allowlisted columns of the review
 * queue, and no other column, no table with row-level security and no write.
 */
@Tag("database")
class DatabaseReaderDatabaseTest {

    private static final String DATABASE = "hephaestus_reader_installed";
    private static final String READER = "hephaestus_reader";
    private static final long ITEM_ID = 917_001L;

    /** The reader's current password: a test that runs the script again sets a new one. */
    private static String password = "reader-" + UUID.randomUUID();

    /** A migrated database with the roles of the chart and one item, which the reader may partly read. */
    private static final TestDatabase INSTALLED = install();

    private static TestDatabase install() {
        TestDatabase database = PostgreSQLTestContainer.createMigratedDatabase(DATABASE);
        PostgreSQLTestContainer.applyDatabaseRoles(DATABASE);
        try (Connection connection = connect(database);
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            // The item's workspace is not part of this fixture: the replica role skips the foreign keys.
            statement.execute("SET LOCAL session_replication_role = replica");
            statement.execute("INSERT INTO public.item (id, workspace_id, kind, source_id) VALUES (" + ITEM_ID + ", "
                    + ITEM_ID + ", 'github.issue', 42)");
            connection.commit();
        } catch (SQLException failure) {
            throw new IllegalStateException("Failed to set up the reader's database", failure);
        }
        ExecResult reader = runReader(lastDay(7), password);
        if (reader.getExitCode() != 0) {
            throw new IllegalStateException("database-reader.sql failed: " + reader.getStderr());
        }
        return database;
    }

    @Test
    void shouldReadAGrantedColumnWhenTheReaderLogsIn() throws SQLException {
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            assertThat(asReader.queryForObject("SELECT kind FROM public.item WHERE id = ?", String.class, ITEM_ID))
                    .isEqualTo("github.issue");
            assertThat(asReader.queryForObject(
                            "SELECT count(*) FROM public.agent_run WHERE state = 'QUEUED'", Long.class))
                    .isNotNull();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT path FROM public.item",
                "SELECT * FROM public.item",
                "SELECT error_message FROM public.review_job",
                "SELECT input FROM public.review_job",
                "SELECT checks FROM public.review",
                "SELECT detail FROM public.review_item",
                "SELECT api_key FROM public.workspace_llm_connection",
                "SELECT base_url FROM public.llm_connection",
                "SELECT title FROM public.issue",
                "SELECT body FROM public.feedback",
                "SELECT count(*) FROM public.personal_goal",
                "SELECT count(*) FROM public.account_export",
                "SELECT count(*) FROM public.mentor_owner",
                "SELECT count(*) FROM public.account",
            })
    void shouldRefuseTheReaderWhenItReadsAColumnOutsideTheAllowlist(String statement) throws SQLException {
        try (Connection connection = connect(asReader())) {
            assertRefused(jdbc(connection), statement, "42501");
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "INSERT INTO public.item (workspace_id, kind, source_id) VALUES (1, 'github.issue', 43)",
                "UPDATE public.item SET removed_at = now() WHERE id = 917001",
                "DELETE FROM public.item WHERE id = 917001",
                "TRUNCATE public.item",
                "CREATE TABLE public.reader_probe (id bigint)",
                "CREATE TEMPORARY TABLE reader_probe (id bigint)",
            })
    void shouldRefuseTheReaderWhenItWritesEvenAfterItLeavesReadOnlyTransactions(String statement) throws SQLException {
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            assertThat(asReader.queryForObject("SHOW transaction_read_only", String.class))
                    .isEqualTo("on");
            // The session setting is a guard rail that the role can change; the grants alone keep it from writing.
            asReader.execute("SET default_transaction_read_only = off");
            assertRefused(asReader, statement, "42501");
        }
        try (Connection connection = connect(INSTALLED)) {
            assertThat(jdbc(connection)
                            .queryForObject(
                                    "SELECT removed_at IS NULL FROM public.item WHERE id = ?", Boolean.class, ITEM_ID))
                    .isTrue();
        }
    }

    @Test
    void shouldGiveTheReaderNoAttributeAndAnExpiringAuditedLoginWhenTheScriptRuns() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            assertThat(asSuperuser.queryForObject("""
                            SELECT NOT (rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication
                                        OR rolinherit)
                                   AND rolcanlogin AND rolconnlimit = 2
                                   AND rolvaliduntil = (?::date + 1)::timestamp AT TIME ZONE 'UTC'
                            FROM pg_roles WHERE rolname = 'hephaestus_reader'
                            """, Boolean.class, lastDay(7)))
                    .isTrue();
            assertThat(asSuperuser.queryForObject(
                            "SELECT count(*) FROM pg_auth_members WHERE member = 'hephaestus_reader'::regrole",
                            Long.class))
                    .isZero();
        }
        String canary = "reader-canary-" + UUID.randomUUID();
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            assertThat(asReader.queryForObject("SHOW statement_timeout", String.class))
                    .isEqualTo("30s");
            asReader.queryForObject("SELECT count(*) FROM public.item WHERE kind = '" + canary + "'", Long.class);
        }
        // log_statement = all for this role: every statement of the reader reaches the server log.
        assertThat(PostgreSQLTestContainer.getLogs()).contains(canary);
    }

    @Test
    void shouldSetANewPasswordAndLastDayWhenTheScriptRunsAgain() throws SQLException {
        String previous = password;
        String next = "reader-" + UUID.randomUUID();
        ExecResult again = runReader(lastDay(7), next);
        assertThat(again.getExitCode()).as(again.getStderr()).isZero();
        password = next;

        assertThatThrownBy(() -> connect(new TestDatabase(INSTALLED.jdbcUrl(), READER, previous)))
                .isInstanceOfSatisfying(
                        SQLException.class,
                        refused -> assertThat(refused.getSQLState()).isEqualTo("28P01"));
        try (Connection connection = connect(asReader())) {
            assertThat(jdbc(connection).queryForObject("SELECT current_user", String.class))
                    .isEqualTo(READER);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"yesterday", "in-40-days", "not-a-date"})
    void shouldRefuseALastDayThatIsMissingPastOrTooFarAhead(String day) {
        String lastDay = switch (day) {
            case "yesterday" -> lastDay(-1);
            case "in-40-days" -> lastDay(40);
            default -> "2026-13-45";
        };
        ExecResult refused = runReader(lastDay, "reader-" + UUID.randomUUID());
        assertThat(refused.getExitCode()).isNotZero();
        assertReaderUnchanged();
    }

    @Test
    void shouldStopWhenPublicWidensTheReaderBeyondItsAllowlist() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            asSuperuser.execute("GRANT SELECT ON public.item TO PUBLIC");
            try {
                ExecResult refused = runReader(lastDay(7), "reader-" + UUID.randomUUID());
                assertThat(refused.getExitCode()).isNotZero();
                assertThat(refused.getStderr()).contains("SELECT on item.path");
            } finally {
                asSuperuser.execute("REVOKE SELECT ON public.item FROM PUBLIC");
            }
        }
        assertReaderUnchanged();
    }

    @Test
    void shouldStopWhenTheReaderHasAnAttributeThatEscapesAGrant() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            asSuperuser.execute("ALTER ROLE hephaestus_reader BYPASSRLS");
            try {
                ExecResult refused = runReader(lastDay(7), "reader-" + UUID.randomUUID());
                assertThat(refused.getExitCode()).isNotZero();
                assertThat(refused.getStderr()).contains("hephaestus_reader must hold no role attribute");
            } finally {
                asSuperuser.execute("ALTER ROLE hephaestus_reader NOBYPASSRLS");
            }
        }
    }

    @Test
    void shouldRefuseToRunWithoutTheQuietSettings() {
        var alone = PostgreSQLTestContainer.runChartSqlAs(
                DATABASE,
                PostgreSQLTestContainer.administrator().username(),
                Map.of("DATABASE_READER_PASSWORD", "reader-" + UUID.randomUUID()),
                List.of("database-reader.sql"));
        assertThat(alone.getExitCode()).isNotZero();
        assertThat(alone.getStderr()).contains("run database-quiet.sql first");
    }

    /** The script hands psql the verifier alone: the process that talks to PostgreSQL never holds the password. */
    @Test
    void shouldGivePsqlNoPasswordWhenTheScriptRuns() {
        String shimDirectory = "/tmp/no-password-psql-" + UUID.randomUUID();
        String shim = "mkdir -p " + shimDirectory + " && printf '#!/bin/sh\\nenv\\n' > " + shimDirectory
                + "/psql && chmod +x " + shimDirectory + "/psql && PATH=" + shimDirectory + ":$PATH ";
        String secret = "reader-" + UUID.randomUUID();
        var result = PostgreSQLTestContainer.execShell(
                shim + "sh /tmp/chart-files/database-reader.sh " + lastDay(7),
                Map.of("DATABASE_READER_PASSWORD", secret));
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        assertThat(result.getStdout())
                .contains("DATABASE_READER_VERIFIER=SCRAM-SHA-256$4096:")
                .doesNotContain("DATABASE_READER_PASSWORD=")
                .doesNotContain(secret);
    }

    /** A refused run rolls back: the reader keeps its password and its last day. */
    private static void assertReaderUnchanged() {
        try (Connection connection = connect(asReader())) {
            assertThat(jdbc(connection).queryForObject("SELECT current_user", String.class))
                    .isEqualTo(READER);
        } catch (SQLException failure) {
            throw new AssertionError("The reader could not log in after a refused run", failure);
        }
    }

    private static void assertRefused(JdbcTemplate jdbc, String statement, String sqlState) {
        assertThatThrownBy(() -> jdbc.execute(statement))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        refused -> assertThat(refused.getSQLState()).isEqualTo(sqlState));
    }

    private static ExecResult runReader(String lastDay, String readerPassword) {
        return PostgreSQLTestContainer.runDatabaseReaderAs(
                DATABASE,
                PostgreSQLTestContainer.administrator().username(),
                lastDay,
                Map.of("DATABASE_READER_PASSWORD", readerPassword));
    }

    private static String lastDay(int daysFromToday) {
        return LocalDate.now(ZoneOffset.UTC).plusDays(daysFromToday).toString();
    }

    private static TestDatabase asReader() {
        return new TestDatabase(INSTALLED.jdbcUrl(), READER, password);
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
    }

    private static JdbcTemplate jdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }
}
