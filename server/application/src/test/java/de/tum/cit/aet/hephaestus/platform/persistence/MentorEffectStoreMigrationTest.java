package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The effect store's rollback restores the previous mentor catalog, with the bodies of the workspace and member
 * erasers. It removes the effects and keeps the requests that they belonged to.
 */
@Tag("database")
class MentorEffectStoreMigrationTest {
    private static final String CHANGELOG = "-feat-mentor-runtime-effect-store.xml";
    private static final String CONTEXT = "prod";

    /** Every column, constraint, index, policy and table flag of the mentor's tables, and its erasers' bodies. */
    private static final String CATALOG = """
            SELECT line FROM (
                SELECT 'column ' || table_name || '.' || column_name || ' ' || data_type || ' '
                    || coalesce(character_maximum_length::text, '') || ' ' || is_nullable || ' '
                    || coalesce(column_default, '') AS line
                FROM information_schema.columns WHERE table_schema = 'public' AND table_name LIKE 'mentor\\_%'
                UNION ALL
                SELECT 'constraint ' || conrelid::regclass::text || ' ' || conname || ' ' || pg_get_constraintdef(oid)
                    || ' validated=' || convalidated
                FROM pg_constraint WHERE conrelid::regclass::text LIKE 'mentor\\_%'
                    OR confrelid::regclass::text LIKE 'mentor\\_%'
                UNION ALL
                SELECT 'index ' || indexdef FROM pg_indexes WHERE schemaname = 'public' AND tablename LIKE 'mentor\\_%'
                UNION ALL
                SELECT 'policy ' || tablename || ' ' || policyname || ' ' || permissive || ' ' || roles::text || ' '
                    || cmd || ' using=' || coalesce(qual, '') || ' check=' || coalesce(with_check, '')
                FROM pg_policies WHERE tablename LIKE 'mentor\\_%'
                UNION ALL
                SELECT 'table ' || relname || ' rls=' || relrowsecurity || ' forced=' || relforcerowsecurity || ' '
                    || coalesce(relacl::text, '')
                FROM pg_class WHERE relkind = 'r' AND relname LIKE 'mentor\\_%'
                UNION ALL
                SELECT 'function ' || pg_get_functiondef(oid) FROM pg_proc
                WHERE proname IN ('mentor_erase_workspace', 'mentor_erase_slack', 'mentor_member_rows',
                    'mentor_erase_member')
            ) catalog ORDER BY line
            """;

    private static final String ROWS = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979600, 'mentor-effect-rollback', 'Mentor effect rollback', 'mentor-effect-rollback', 'ORG',
                'ACTIVE');
            INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                producer, revision, state)
            VALUES ('00000000-0000-0000-0000-000000979601', 1, 7, 979600, 'D1', 'm1', 'MENTOR', '1', 'LIVE');
            INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation)
            VALUES ('00000000-0000-0000-0000-000000979602', 1, '00000000-0000-0000-0000-000000979601', 1, 'OPEN',
                'SLACK', 'D1', 1, 1, 1, 'PERSONAL', now(), now(), '1', 'e1', 0);
            INSERT INTO mentor_effect(id, account_id, owner_kind, workspace_id, request_id, request_version,
                effect_key, kind, audience_transport, audience_container_id, transport, route_team_id,
                route_channel_id, route_source_ts, route_connection_id, route_linked_account_id, route_native_asker_id,
                route_fingerprint, scope_account_generation, scope_reader_epoch, scope_consent_epoch, scope_authority,
                deadline, marker, delivery_generation, created_at)
            VALUES ('00000000-0000-0000-0000-000000979603', 1, 'PERSONAL', 979600,
                    '00000000-0000-0000-0000-000000979602', 1, 'request:1:terminal', 'ANSWER', 'SLACK', 'D1', 'SLACK',
                    'T1', 'D1', '1', 7, 1, 'U1', 'f', 1, 1, 1, 'SLACK', now(), 'm', 0, now()),
                ('00000000-0000-0000-0000-000000979604', 1, 'PERSONAL', 979600, NULL, NULL, 'notice:1:7',
                    'RETENTION_NOTICE', 'SLACK', 'D1', 'SLACK', 'T1', 'D1', '1', 7, 1, 'U1', 'f', 1, 1, 1, 'SLACK',
                    now(), 'm', NULL, now());
            """;

    @Test
    void shouldRestoreThePreviousCatalogAndKeepTheRequestsOnRollback() throws Exception {
        String name = "mentor_effect_store_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        List<@Nullable String> before = PracticeMigrationFixture.column(owner, CATALOG);

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        List<@Nullable String> after = PracticeMigrationFixture.column(owner, CATALOG);
        assertThat(after).as("the catalog sees the change set").isNotEqualTo(before);
        PracticeMigrationFixture.execute(owner, ROWS);

        liquibase(owner, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG));

        assertThat(PracticeMigrationFixture.column(owner, CATALOG)).containsExactlyElementsOf(before);
        assertThat(PracticeMigrationFixture.column(owner, "SELECT id::text FROM mentor_request WHERE account_id = 1"))
                .as("the request of the removed effects stays")
                .containsExactly("00000000-0000-0000-0000-000000979602");

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(owner, CATALOG)).containsExactlyElementsOf(after);
    }

    private interface LiquibaseStep {
        void run(Liquibase liquibase) throws Exception;
    }

    private static void liquibase(TestDatabase database, LiquibaseStep step) throws Exception {
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            step.run(liquibase);
        }
    }
}
