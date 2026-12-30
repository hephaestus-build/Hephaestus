package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ReportDraftCleanupMigrationTest {
    private static final String CHANGELOG = "-refactor-report-draft-cleanup.xml";
    private static final String DELETE_ACCOUNT = "DELETE FROM account WHERE id = 989101";
    private static final String DELETE_WORKSPACE = "DELETE FROM workspace WHERE id = 989102";

    @Test
    void shouldProtectExistingReportsAndRestoreBothCascadesAndDraftCleanupOnRollback() throws Exception {
        String name = "report_draft_cleanup";
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO account(id, display_name) VALUES (989101, 'First'), (989102, 'Second');
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (989102, 'reports', 'Reports', 'reports', 'ORG', 'ACTIVE');
                INSERT INTO product_feedback(id, account_id, workspace_id, kind, message, submission_minute, created_at)
                VALUES (gen_random_uuid(), 989101, NULL, 'BUG', 'First report', now(), now()),
                       (gen_random_uuid(), 989102, 989102, 'BUG', 'Second report', now(), now());
                INSERT INTO agent_run(id, kind, band, concurrency_key, state, lease_epoch, started_at, leased_until, deadline)
                SELECT gen_random_uuid(), 'DRAFT_REPORT', 'BACKGROUND', 'draft:' || id || ':1', 'LEASED', 1,
                       now(), now() + interval '2 minutes', now() + interval '1 hour'
                  FROM product_feedback WHERE account_id IN (989101, 989102);
                INSERT INTO llm_usage_event(id, job_type, source_type, source_id, source_attempt, model_kind,
                    funding_source, run_id, lease_epoch, initial_pricing_state, pricing_state, call_state,
                    cost_bound_usd, occurred_at, started_at)
                SELECT gen_random_uuid(), 'REPORT_DRAFT', 'PRODUCT_FEEDBACK_DRAFT', p.id, 1, 'CHAT',
                       'INSTANCE', r.id, 1, 'PRICED', 'UNPRICED', 'OPEN', 0.25, now(), now()
                  FROM product_feedback p JOIN agent_run r ON r.concurrency_key = 'draft:' || p.id || ':1'
                 WHERE p.account_id IN (989101, 989102)
                """);
        var before = rows(owner);
        assertThat(before).hasSize(2);
        var original = cleanup(owner);
        assertThat(original).hasSize(1);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(rows(owner)).isEqualTo(before);
            assertThat(cleanup(owner)).isEmpty();
            assertThat(PracticeMigrationFixture.column(owner, """
                    SELECT conname FROM pg_constraint WHERE conrelid = 'product_feedback'::regclass
                       AND confdeltype = 'r' AND convalidated ORDER BY conname
                    """))
                    .containsExactly("sfk_product_feedback_account", "sfk_product_feedback_workspace");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, DELETE_ACCOUNT))
                    .hasStackTraceContaining("sfk_product_feedback_account");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, DELETE_WORKSPACE))
                    .hasStackTraceContaining("sfk_product_feedback_workspace");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(rows(owner)).isEqualTo(before);
        assertThat(cleanup(owner)).isEqualTo(original);
        PracticeMigrationFixture.execute(owner, DELETE_ACCOUNT);
        PracticeMigrationFixture.execute(owner, DELETE_WORKSPACE);
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT id FROM product_feedback WHERE account_id IN (989101, 989102)
                UNION ALL SELECT id FROM agent_run WHERE kind = 'DRAFT_REPORT'
                """)).isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT call_state FROM llm_usage_event WHERE source_type = 'PRODUCT_FEEDBACK_DRAFT'
                  AND run_id IS NULL AND measurement_verification = 'UNVERIFIABLE' AND cost_bound_usd = 0.25
                """)).containsExactly("SETTLED", "SETTLED");
    }

    private static List<@Nullable String> rows(TestDatabase owner) {
        return PracticeMigrationFixture.column(owner, """
                SELECT to_jsonb(p)::text || to_jsonb(r)::text || to_jsonb(e)::text
                FROM product_feedback p JOIN llm_usage_event e ON e.source_id = p.id
                JOIN agent_run r ON r.id = e.run_id WHERE p.account_id IN (989101, 989102) ORDER BY p.id
                """);
    }

    private static List<@Nullable String> cleanup(TestDatabase owner) {
        return PracticeMigrationFixture.column(owner, """
                SELECT pg_get_functiondef(p.oid) || coalesce(pg_get_triggerdef(t.oid), '')
                FROM pg_proc p LEFT JOIN pg_trigger t ON t.tgfoid = p.oid
                WHERE p.oid = to_regprocedure('public.detach_product_feedback_draft_usage()')
                """);
    }
}
