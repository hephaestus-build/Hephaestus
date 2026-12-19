package de.tum.cit.aet.hephaestus.accounts.auth.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * The months of {@code auth_event} start at midnight in Europe/Berlin, the zone that the server and its migrations set.
 * A month that another session created in UTC has other limits. pg_partman then cannot create the month after it, and
 * only logs a warning.
 */
@Tag("database")
class AuthEventPartitionMaintenanceDatabaseTest {

    private static final TestDatabase INSTALLED = install();

    private static final String MONTHS = """
            FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
            WHERE i.inhparent = 'public.auth_event'::regclass AND c.relname <> 'auth_event_default'
            """;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private static TestDatabase install() {
        TestDatabase database = PostgreSQLTestContainer.createDatabase("hephaestus_auth_event_months");
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_auth_event_months");
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "dev,prod");
        return database;
    }

    @Test
    void shouldContinueTheMonthsWithoutAGapWhenTheSessionRunsInUtc() throws SQLException {
        TestDatabase database = TestDatabaseCleanup.copyDatabase("hephaestus_auth_event_utc_session", INSTALLED);
        try (Connection owner = connect(PostgreSQLTestContainer.asOwner(database), "Europe/Berlin");
                Connection server = connect(PostgreSQLTestContainer.asApplication(database), "UTC")) {
            List<@Nullable String> installed = months(owner);
            dropNewestMonth(owner);

            maintain(server);

            assertThat(months(owner)).containsAll(installed);
            assertMonthsFollowEachOtherAtMidnight(owner);
            assertThat(completedRuns("success")).isEqualTo(1);
        }
    }

    @Test
    void shouldFailInsteadOfSkippingWhenAMonthHasOtherLimits() throws SQLException {
        TestDatabase database = TestDatabaseCleanup.copyDatabase("hephaestus_auth_event_utc_month", INSTALLED);
        try (Connection owner = connect(PostgreSQLTestContainer.asOwner(database), "Europe/Berlin");
                Connection server = connect(PostgreSQLTestContainer.asApplication(database), "Europe/Berlin")) {
            createNewestMonthInUtc(database, owner);
            List<@Nullable String> before = months(owner);

            assertThatThrownBy(() -> maintain(server))
                    .hasMessageContaining("pg_partman did not complete the maintenance of public.auth_event");

            assertThat(months(owner)).isEqualTo(before);
            assertThat(completedRuns("failure")).isEqualTo(1);
            assertThat(completedRuns("success")).isZero();
        }
    }

    /** The repair of docs/admin/production-operations-runbook.mdx § Repair the months of authentication events. */
    @Test
    void shouldKeepEveryEventWhenTheRunbookReplacesAMonthWithOtherLimits() throws SQLException {
        TestDatabase database = TestDatabaseCleanup.copyDatabase("hephaestus_auth_event_repair", INSTALLED);
        try (Connection owner = connect(PostgreSQLTestContainer.asOwner(database), "Europe/Berlin");
                Connection server = connect(PostgreSQLTestContainer.asApplication(database), "Europe/Berlin")) {
            createNewestMonthInUtc(database, owner);
            List<@Nullable String> wrong = monthsWithOtherLimits(owner);
            // The first hour of the month in Berlin is before the month in UTC, so no month holds it.
            insertEvent(
                    owner,
                    1,
                    "(SELECT min(" + start() + ") " + MONTHS + " AND " + wrongLimits() + ") - interval '30 minutes'");
            insertEvent(
                    owner,
                    2,
                    "(SELECT min(" + start() + ") " + MONTHS + " AND " + wrongLimits() + ") + interval '3 days'");
            assertThat(partitionsOfEvents(owner)).containsExactly("auth_event_default", wrong.getFirst());

            var drops = new StringBuilder();
            for (String month : wrong) {
                drops.append("INSERT INTO auth_event_moved SELECT * FROM ")
                        .append(month)
                        .append(";\n");
                drops.append("DROP TABLE ").append(month).append(";\n");
            }
            jdbc(owner).execute("""
                    BEGIN;
                    LOCK TABLE auth_event IN ACCESS EXCLUSIVE MODE;
                    CREATE TABLE auth_event_moved AS TABLE auth_event_default;
                    TRUNCATE auth_event_default;
                    """ + drops + """
                    SELECT maintain_auth_event_partitions();
                    INSERT INTO auth_event SELECT * FROM auth_event_moved;
                    DROP TABLE auth_event_moved;
                    COMMIT;
                    """);

            assertMonthsFollowEachOtherAtMidnight(owner);
            assertThat(partitionsOfEvents(owner)).containsExactly(wrong.getFirst(), wrong.getFirst());
            maintain(server);
            assertThat(completedRuns("success")).isEqualTo(1);
        }
    }

    private void maintain(Connection server) {
        new AuthEventPartitionMaintenance(jdbc(server), new PrivacyJobMetrics(registry)).maintain();
    }

    private double completedRuns(String outcome) {
        return registry.get("privacy.job.completed")
                .tags("job", "auth_event_retention", "outcome", outcome)
                .counter()
                .count();
    }

    /** Leaves a newest month with limits at midnight in UTC, and one more month to create. */
    private static void createNewestMonthInUtc(TestDatabase database, Connection owner) throws SQLException {
        dropNewestMonth(owner);
        try (Connection utc = connect(PostgreSQLTestContainer.asOwner(database), "UTC")) {
            jdbc(utc).execute("SELECT partman.run_maintenance(p_parent_table := 'public.auth_event')");
        }
        assertThat(monthsWithOtherLimits(owner)).isNotEmpty();
        jdbc(owner)
                .update(
                        "UPDATE partman.part_config SET premake = premake + 1 WHERE parent_table = 'public.auth_event'");
    }

    private static void dropNewestMonth(Connection owner) {
        jdbc(owner)
                .execute("DROP TABLE "
                        + jdbc(owner).queryForObject("SELECT max(c.oid::regclass::text) " + MONTHS, String.class));
    }

    private static List<@Nullable String> months(Connection owner) {
        return jdbc(owner)
                .queryForList(
                        "SELECT c.relname || ' ' || pg_get_expr(c.relpartbound, c.oid) " + MONTHS + " ORDER BY 1",
                        String.class);
    }

    private static List<@Nullable String> monthsWithOtherLimits(Connection owner) {
        return jdbc(owner)
                .queryForList(
                        "SELECT c.relname::text " + MONTHS + " AND " + wrongLimits() + " ORDER BY 1", String.class);
    }

    private static void assertMonthsFollowEachOtherAtMidnight(Connection owner) {
        assertThat(monthsWithOtherLimits(owner)).isEmpty();
        assertThat(jdbc(owner)
                        .queryForObject(
                                "SELECT count(*) - 1 - count(*) FILTER (WHERE continues) FROM (SELECT " + start()
                                        + " = lag(" + end() + ") OVER (ORDER BY " + start() + ") AS continues " + MONTHS
                                        + ") months",
                                Long.class))
                .isZero();
    }

    private static void insertEvent(Connection owner, int id, String occurredAt) {
        jdbc(owner)
                .update("INSERT INTO auth_event (id, occurred_at, event_type, result) VALUES (" + id + ", " + occurredAt
                        + ", 'LOGIN', 'SUCCESS')");
    }

    private static List<@Nullable String> partitionsOfEvents(Connection owner) {
        return jdbc(owner)
                .queryForList(
                        "SELECT tableoid::regclass::text FROM auth_event WHERE id IN (1, 2) ORDER BY id", String.class);
    }

    private static String start() {
        return limit("FROM");
    }

    private static String end() {
        return limit("TO");
    }

    private static String limit(String bound) {
        return "substring(pg_get_expr(c.relpartbound, c.oid) FROM '" + bound + " \\(''([^'']+)''\\)')::timestamptz";
    }

    private static String wrongLimits() {
        return "pg_get_expr(c.relpartbound, c.oid) NOT LIKE '%-01 00:00:00+__''%-01 00:00:00+__''%'";
    }

    private static Connection connect(TestDatabase database, String timeZone) throws SQLException {
        Connection connection =
                DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
        jdbc(connection).execute("SET TIME ZONE '" + timeZone + "'");
        return connection;
    }

    private static JdbcTemplate jdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }
}
