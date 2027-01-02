package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
class InstallationSpendDatabaseTest {
    private static final OffsetDateTime FROM =
            OffsetDateTime.now(ZoneOffset.UTC).withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS);
    private static final Map<String, Object> PARAMS = month(FROM);

    private static final String INSTALLATION = LlmBudgetRepository.INSTALLATION_BALANCE;
    private static final String WORKSPACE =
            LlmBudgetRepository.CURRENT + " WHERE b.workspace_id = :workspaceId AND b.purse = 'INSTANCE'";

    @Test
    void shouldChargeOnlyTheCallsOfEachPurseWhenTheMonthIncludesCallsWithoutAWorkspace() throws Exception {
        var db = TestDatabaseCleanup.createMigratedDatabase("installation_spend");
        NativeOrganization.seed(db);
        NativeOrganization.workspaces(db, LongStream.rangeClosed(980000, 980100).toArray());
        try (var connection =
                DriverManager.getConnection(NativeOrganization.jdbcUrl(db), db.username(), db.password())) {
            var jdbc = new NamedParameterJdbcTemplate(new SingleConnectionDataSource(connection, true));
            boolean timed = Boolean.getBoolean("heph.measure.spend");
            int batches = timed ? 5_000 : 200;
            seed(jdbc, batches);
            jdbc.getJdbcOperations().execute("ANALYZE llm_usage_event");

            var personal = query("personalSpend");
            var purse = jdbc.queryForMap(WORKSPACE, PARAMS);
            assertCents(purse, "confirmed_usd", 37 * batches);
            assertCents(purse, "upper_bound_usd", 6 * batches);
            assertCents(purse, "open_usd", 2 * batches);
            assertThat(purse).containsEntry("unknown", true);
            var own = jdbc.queryForMap(
                    LlmBudgetRepository.CURRENT + " WHERE b.workspace_id = :workspaceId AND b.purse = 'WORKSPACE'",
                    PARAMS);
            assertCents(own, "confirmed_usd", 1);
            assertCents(own, "open_usd", 2);
            assertThat(own).containsEntry("unknown", false);

            var people = jdbc.queryForMap(personal, PARAMS);
            assertCents(people, "shared", 11 * batches);
            assertCents(people, "account", 6 * batches);
            assertThat(people).containsEntry("unknown", true);

            // Shared workspaces, probes, drafts and personal calls all count. The workspace provider does not.
            var installation = jdbc.queryForMap(INSTALLATION, PARAMS);
            assertCents(installation, "confirmed_usd", 92 * batches);
            assertCents(installation, "upper_bound_usd", 18 * batches);
            assertCents(installation, "open_usd", 6 * batches);
            assertThat(installation).containsEntry("unknown", true);

            // The organization's limit covers both purses of its workspaces and personal calls, not the probes and
            // drafts.
            var purses = jdbc.getJdbcOperations().queryForMap("""
                            SELECT sum(c.confirmed) AS confirmed_usd, sum(c.bounded) AS upper_bound_usd
                            FROM llm_usage_event e CROSS JOIN LATERAL public.llm_charge(e) c
                            WHERE c.purse IN ('INSTANCE','WORKSPACE','PERSONAL')
                              AND date_trunc('month', e.occurred_at AT TIME ZONE 'UTC')
                                  = date_trunc('month', clock_timestamp() AT TIME ZONE 'UTC')
                            """);
            var organization = jdbc.getJdbcOperations()
                    .queryForMap(
                            "SELECT confirmed_usd, upper_bound_usd FROM llm_budget" + LlmBudgetRepository.ORGANIZATION);
            assertThat(organization).isEqualTo(purses);

            if (timed) {
                connection.setAutoCommit(false);
                var sql = jdbc.getJdbcOperations();
                var report = new StringBuilder("MEASURE ")
                        .append(sql.queryForObject("SELECT version()", String.class))
                        .append('\n');
                sql.queryForList(
                        "SELECT id FROM llm_budget WHERE workspace_id IS NULL OR workspace_id = 980000 ORDER BY workspace_id NULLS FIRST, purse FOR UPDATE");
                measure(jdbc, "installation", INSTALLATION, report);
                measure(jdbc, "workspace", WORKSPACE, report);
                measure(jdbc, "personal", personal, report);
                connection.rollback();
                System.out.print(report);
            }
        }
    }

    @Test
    void shouldKeepPersonalSpendInItsOrganizationAfterErasureAndExposeOnlyTotalsToTheFirstHost() {
        var database = TestDatabaseCleanup.createMigratedDatabase("organization_spend");
        var owner = PostgreSQLTestContainer.asOwner(database);
        PostgreSQLTestContainer.ownerJdbc(database).update("""
                INSERT INTO organization(id,name,host,first_organization)
                VALUES (978000,'Setup','setup.example.test',true)
                """);
        var first = client(NativeOrganization.inWorkspace(
                PostgreSQLTestContainer.asApplication(NativeOrganization.bind(database)),
                OrganizationJobs.NO_WORKSPACE));
        var other = client(NativeOrganization.inWorkspace(
                NativeOrganization.otherApplication(owner), OrganizationJobs.NO_WORKSPACE));
        personalCall(first, 980010, 7);
        personalCall(other, 980011, 9);
        assertThat(other.update("UPDATE llm_usage_event SET payer_account_id=NULL WHERE payer_account_id=980011"))
                .isOne();

        String personal = "SELECT confirmed_usd FROM llm_budget WHERE purse='PERSONAL'";
        assertThat(first.queryForObject(personal, BigDecimal.class)).isEqualByComparingTo("7");
        assertThat(other.queryForObject(personal, BigDecimal.class)).isEqualByComparingTo("9");
        assertThat(other.queryForList(
                        "SELECT payer_account_id FROM llm_usage_event WHERE payer_account_id IS NOT NULL"))
                .isEmpty();
        assertThat(first.queryForList("SELECT payer_account_id FROM llm_usage_event", Long.class))
                .containsExactly(980010L);
        for (var client : List.of(first, other)) {
            assertThat(client.queryForObject(
                            "SELECT confirmed_usd FROM llm_budget WHERE purse='ORGANIZATION'", BigDecimal.class))
                    .isEqualByComparingTo(client.equals(first) ? "7" : "9");
        }
        String totals = "SELECT * FROM public.llm_organization_totals(?) ORDER BY organization_id";
        var rows = first.queryForList(totals, FROM.toLocalDate());
        assertThat(rows).hasSize(2);
        assertThat(rows.getFirst())
                .containsOnlyKeys("organization_id", "confirmed_usd", "upper_bound_usd", "unmeasured_calls", "unknown");
        assertCents(rows.getFirst(), "confirmed_usd", 700);
        assertCents(rows.getLast(), "confirmed_usd", 900);
        assertThat(other.queryForList(totals, FROM.toLocalDate())).isEmpty();
        assertThat(first.queryForObject(
                        "SELECT confirmed_usd FROM llm_budget WHERE purse='INSTALLATION'", BigDecimal.class))
                .isEqualByComparingTo("16");
    }

    /** Workspaces of one organization share a pool, so a caller counts all of them. It never counts another organization. */
    @Test
    void shouldCountAPoolAndListTheWorkspacesWithModelsOnlyInsideTheBoundOrganization() {
        var database = TestDatabaseCleanup.createMigratedDatabase("pool_capacity");
        NativeOrganization.seed(database);
        NativeOrganization.workspaces(database, 980020, 980021);
        var own = PostgreSQLTestContainer.asApplication(NativeOrganization.bind(database));
        var other = NativeOrganization.otherApplication(PostgreSQLTestContainer.asOwner(database));
        var setup = PostgreSQLTestContainer.ownerJdbc(database);
        setup.update("""
                INSERT INTO workspace(id, organization_id, slug, display_name, account_login, account_type, status)
                VALUES (980030, 978100, 'pool-other', 'Other', 'pool-other', 'ORG', 'ACTIVE')
                """);
        setup.update("INSERT INTO llm_call_pool(id, slug, display_name, created_at) VALUES (980040, 'p', 'P', now())");
        poolCall(client(NativeOrganization.inWorkspace(own, 980020)), 980020);
        poolCall(client(NativeOrganization.inWorkspace(own, 980021)), 980021);
        poolCall(client(NativeOrganization.inWorkspace(other, 980030)), 980030);

        assertThat(busy(client(NativeOrganization.inWorkspace(own, 980020)), 980020))
                .isEqualTo(2);
        assertThat(busy(client(NativeOrganization.inWorkspace(other, 980030)), 980030))
                .isEqualTo(1);
        assertThatThrownBy(() -> busy(client(NativeOrganization.inWorkspace(own, 980020)), 980021))
                .hasStackTraceContaining("another workspace is bound");

        for (long workspace : List.of(980020L, 980030L)) setup.update("""
                    INSERT INTO workspace_llm_connection(
                        workspace_id, slug, display_name, base_url, api_protocol, created_at)
                    VALUES (?, 'own', 'Own', 'https://model.example.test', 'openai-completions', now())
                    """, workspace);
        String withModels = "SELECT * FROM public.workspaces_with_models()";
        assertThat(client(own).queryForList(withModels, Long.class)).containsExactly(980020L);
        assertThat(client(other).queryForList(withModels, Long.class)).containsExactly(980030L);
    }

    private static void poolCall(JdbcTemplate jdbc, long workspace) {
        jdbc.update("""
                INSERT INTO llm_usage_event(id, workspace_id, job_type, source_type, source_id, source_attempt,
                    model_kind, call_state, cost_bound_usd, started_at, occurred_at, dispatched_at, runtime_pool_id,
                    runtime_expires_at, runtime_call)
                VALUES (gen_random_uuid(), ?, 'RUNTIME_SESSION', 'CONVERSATION_TURN', gen_random_uuid(), 1, 'CHAT',
                    'OPEN', 0.10, now(), now(), now(), 980040, now() + interval '1 minute', 'call')
                """, workspace);
    }

    private static long busy(JdbcTemplate jdbc, long workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT busy FROM public.runtime_capacity(980040, ?, gen_random_uuid())", Long.class, workspace));
    }

    private static JdbcTemplate client(PostgreSQLTestContainer.TestDatabase database) {
        return new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    private static void personalCall(JdbcTemplate jdbc, long account, int charge) {
        jdbc.update("INSERT INTO account(id,display_name) VALUES (?, 'Same person')", account);
        jdbc.update("""
                INSERT INTO llm_usage_event(id,payer_account_id,job_type,source_type,source_id,model_kind,call_state,
                        cost_usd,cost_bound_usd,funding_source,pricing_state,initial_pricing_state,
                        measurement_verification,unreported_calls,lease_epoch,started_at,occurred_at)
                VALUES (gen_random_uuid(),?,'PERSONAL_CONVERSATION','PERSONAL_CONVERSATION',gen_random_uuid(),
                        'CHAT','ENDED',?,?,'INSTANCE','PRICED','PRICED','VERIFIED',0,1,?,?)
                """, account, charge, charge, FROM, FROM);
    }

    private static Map<String, Object> month(OffsetDateTime from) {
        return Map.of("from", from, "at", from, "to", from.plusMonths(1), "workspaceId", 980000L, "accountId", 980001L);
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
                """);
        // Each batch has 100 instance calls.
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
                        ('PROBE',                   NULL, NULL, 'ENDED',   0.01, 0.04,  2),
                        ('PROBE',                   NULL, NULL, 'OPEN',    0.00, 0.02,  1),
                        ('PROBE',                   NULL, NULL, 'SETTLED', NULL, 0.04,  1),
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
