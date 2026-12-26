package de.tum.cit.aet.hephaestus.workflows.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
class InstallationSpendDatabaseTest {
    private static final OffsetDateTime FROM = OffsetDateTime.parse("2030-01-01T00:00:00Z");
    private static final Map<String, Object> PARAMS = month(FROM);

    private static final String INSTALLATION =
            """
            SELECT COALESCE(SUM(%s), 0) AS spend,
                   COALESCE(SUM(e.cost_bound_usd) FILTER (WHERE e.call_state = 'OPEN'), 0) AS held,
                   COALESCE(BOOL_OR(%s), false) AS unknown
            FROM llm_usage_event e
            WHERE e.funding_source = 'INSTANCE' AND e.occurred_at >= :from AND e.occurred_at < :to
            """.formatted(LlmUsageEventRepository.SPEND, LlmUsageEventRepository.UNKNOWN);

    @Test
    void shouldChargeOnlyTheCallsOfEachPurseWhenTheMonthIncludesCallsWithoutAWorkspace() throws Exception {
        var db = TestDatabaseCleanup.createMigratedDatabase("installation_spend");
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password())) {
            var jdbc = new NamedParameterJdbcTemplate(new SingleConnectionDataSource(connection, true));
            boolean timed = Boolean.getBoolean("heph.measure.spend");
            int batches = timed ? 5_000 : 200;
            seed(jdbc, batches);
            jdbc.getJdbcOperations().execute("ANALYZE llm_usage_event");

            var workspace = query("purseSpend");
            var personal = query("personalSpend");
            var purse = jdbc.queryForMap(workspace, PARAMS);
            assertCents(purse, "instanceUsd", 43 * batches);
            assertCents(purse, "instanceOpenUsd", 2 * batches);
            assertCents(purse, "ownProviderUsd", 3);
            assertCents(purse, "ownProviderOpenUsd", 2);
            assertThat(purse.get("instanceUnknown")).isEqualTo(true);
            assertThat(purse.get("ownProviderUnknown")).isEqualTo(false);

            var people = jdbc.queryForMap(personal, PARAMS);
            assertCents(people, "shared", 11 * batches);
            assertCents(people, "account", 6 * batches);
            assertThat(people).containsEntry("unknown", true);

            // Cents per batch: 43 in the large workspace, 48 elsewhere, 3 in probes, 5 in drafts and 11 personal.
            var installation = jdbc.queryForMap(INSTALLATION, PARAMS);
            assertCents(installation, "spend", 110 * batches);
            assertCents(installation, "held", 6 * batches);
            assertThat(installation).containsEntry("unknown", true);

            // Both calls in the previous month settled at a bound. Neither makes spend unknown.
            var previous = month(FROM.minusMonths(1));
            assertThat(jdbc.queryForMap(workspace, previous).get("instanceUnknown"))
                    .isEqualTo(false);
            assertThat(jdbc.queryForMap(personal, previous)).containsEntry("unknown", false);
            var settled = jdbc.queryForMap(INSTALLATION, previous);
            assertCents(settled, "spend", 200);
            assertCents(settled, "held", 0);
            assertThat(settled).containsEntry("unknown", false);

            if (timed) {
                connection.setAutoCommit(false);
                var sql = jdbc.getJdbcOperations();
                var report = new StringBuilder("MEASURE ")
                        .append(sql.queryForObject("SELECT version()", String.class))
                        .append('\n');
                sql.queryForObject("SELECT id FROM instance_llm_settings WHERE id = 1 FOR UPDATE", Integer.class);
                measure(jdbc, "installation", INSTALLATION, report);
                measure(jdbc, "workspace", workspace, report);
                measure(jdbc, "personal", personal, report);
                connection.rollback();
                System.out.print(report);
            }
        }
    }

    private static Map<String, Object> month(OffsetDateTime from) {
        return Map.of("from", from, "to", from.plusMonths(1), "workspaceId", 980000L, "accountId", 980001L);
    }

    private static String query(String method) throws NoSuchMethodException {
        return LlmUsageEventRepository.class
                .getMethod(method, long.class, Instant.class, Instant.class)
                .getAnnotation(Query.class)
                .value();
    }

    private static void assertCents(Map<String, ?> row, String column, int cents) {
        assertThat((BigDecimal) row.get(column)).as(column).isEqualByComparingTo(BigDecimal.valueOf(cents, 2));
    }

    private static void seed(NamedParameterJdbcTemplate jdbc, int batches) {
        jdbc.getJdbcOperations().execute("""
                INSERT INTO account(id, display_name) VALUES (980001, 'First'), (980002, 'Second');
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                SELECT w, 'spend-' || w, 'Spend ' || w, 'spend-' || w, 'ORG', 'ACTIVE'
                FROM generate_series(980000, 980100) w
                """);
        // Each batch has 100 instance calls. Only closed drafts can have no run.
        int inserted = jdbc.update("""
                WITH calls(source, workspace, payer, state, cost, bound, funding, booked) AS (
                    SELECT source, workspace, payer, state, cost, bound, 'INSTANCE',
                           :from + (:to - :from) * batch / :batches
                    FROM generate_series(0, :batches - 1) batch
                    CROSS JOIN LATERAL (VALUES
                        ('MENTOR_ATTEMPT',        980000, NULL, 'ENDED',   0.01, 0.04, 37),
                        ('MENTOR_ATTEMPT',        980000, NULL, 'OPEN',    0.00, 0.02,  1),
                        ('MENTOR_ATTEMPT',        980000, NULL, 'SETTLED', NULL, 0.04,  1),
                        ('MENTOR_ATTEMPT',        980000, NULL, 'ENDED',   NULL, NULL,  1),
                        ('REVIEW_JOB', 980001 + batch % 100, NULL, 'ENDED', 0.01, 0.04, 48),
                        ('PROBE',                   NULL, NULL, 'ENDED',   0.01, 0.04,  1),
                        ('PROBE',                   NULL, NULL, 'OPEN',    0.00, 0.02,  1),
                        ('PRODUCT_FEEDBACK_DRAFT',  NULL, NULL, 'ENDED',   0.01, 0.04,  1),
                        ('PRODUCT_FEEDBACK_DRAFT',  NULL, NULL, 'SETTLED', NULL, 0.04,  1),
                        ('PERSONAL_CONVERSATION', NULL, 980001, 'ENDED',   0.01, 0.04,  4),
                        ('PERSONAL_CONVERSATION', NULL, 980001, 'OPEN',    0.00, 0.02,  1),
                        ('PERSONAL_CONVERSATION', NULL, 980002, 'ENDED',   0.01, 0.04,  1),
                        ('PERSONAL_CONVERSATION', NULL, 980002, 'SETTLED', NULL, 0.04,  1),
                        ('PERSONAL_CONVERSATION', NULL, 980002, 'ENDED',   NULL, NULL,  1)
                    ) shape(source, workspace, payer, state, cost, bound, copies)
                    CROSS JOIN generate_series(1, copies)
                    UNION ALL VALUES
                        ('MENTOR_ATTEMPT', 980000, NULL, 'ENDED', 0.01, 0.04, 'WORKSPACE', :from),
                        ('MENTOR_ATTEMPT', 980000, NULL, 'OPEN',  0.00, 0.02, 'WORKSPACE', :from),
                        ('REVIEW_JOB', 980000, NULL, 'SETTLED', NULL, 1, 'INSTANCE', :from - interval '1 second'),
                        ('REVIEW_JOB', 980000, NULL, 'ENDED', 1, 1, 'INSTANCE', :to),
                        ('PERSONAL_CONVERSATION', NULL, 980001, 'SETTLED', NULL, 1, 'INSTANCE', :from - interval '1 second'),
                        ('PERSONAL_CONVERSATION', NULL, 980001, 'ENDED', 1, 1, 'INSTANCE', :to)
                )
                INSERT INTO llm_usage_event(id, workspace_id, payer_account_id, job_type, source_type, source_id,
                    model_kind, call_state, cost_usd, cost_bound_usd, funding_source, pricing_state, initial_pricing_state,
                    measurement_verification, unreported_calls, lease_epoch, settle_after, started_at, occurred_at)
                SELECT gen_random_uuid(), workspace, payer, source, source, gen_random_uuid(), 'CHAT', state,
                    cost, bound, funding, CASE WHEN cost IS NULL THEN 'UNPRICED' ELSE 'PRICED' END,
                    CASE WHEN bound IS NULL THEN 'UNPRICED' ELSE 'PRICED' END,
                    CASE state WHEN 'SETTLED' THEN 'UNVERIFIABLE' WHEN 'OPEN' THEN 'UNKNOWN' ELSE 'VERIFIED' END,
                    CASE WHEN state = 'SETTLED' THEN 1 ELSE 0 END, CASE WHEN payer IS NOT NULL THEN 1 END,
                    CASE WHEN state = 'OPEN' THEN booked + interval '1 minute' END, booked, booked
                FROM calls
                """, Map.of("from", FROM, "to", FROM.plusMonths(1), "batches", batches));
        assertThat(inserted).isEqualTo(100 * batches + 6);
    }

    private static void measure(NamedParameterJdbcTemplate jdbc, String name, String query, StringBuilder report) {
        for (int i = 0; i < 10; i++) {
            jdbc.queryForMap(query, PARAMS);
        }
        long[] nanos = new long[100];
        for (int i = 0; i < nanos.length; i++) {
            long start = System.nanoTime();
            jdbc.queryForMap(query, PARAMS);
            nanos[i] = System.nanoTime() - start;
        }
        Arrays.sort(nanos);
        report.append(String.format(
                Locale.ROOT, "MEASURE %s p50=%.3f ms p95=%.3f ms%n", name, nanos[49] / 1e6, nanos[94] / 1e6));
        for (var line : jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + query, PARAMS, String.class)) {
            report.append("MEASURE ").append(name).append(' ').append(line).append('\n');
        }
    }
}
