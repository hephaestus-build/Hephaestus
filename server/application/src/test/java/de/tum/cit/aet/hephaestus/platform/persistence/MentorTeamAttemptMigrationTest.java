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
 * The team-attempt rollback restores the previous mentor catalog. It removes a team's attempt that has no account and
 * every basis, and keeps a person's attempt.
 */
@Tag("database")
class MentorTeamAttemptMigrationTest {
    private static final String CHANGELOG = "-feat-mentor-runtime-team-attempt.xml";
    private static final String CONTEXT = "prod";

    /** Every column, constraint, index, policy and table flag of the mentor's tables. */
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
            ) catalog ORDER BY line
            """;

    private static final String ROWS = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979500, 'mentor-attempt-rollback', 'Mentor attempt rollback', 'mentor-attempt-rollback', 'ORG',
                'ACTIVE');
            INSERT INTO project_team(id, workspace_id, name, created_at)
            VALUES ('00000000-0000-0000-0000-000000979501', 979500, 'Team', now());
            INSERT INTO item(id, workspace_id, kind, source_id, created_at)
            VALUES (979500, 979500, 'test.item', 979500, now());
            INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at)
            VALUES ('00000000-0000-0000-0000-000000979502', 979500, 979500, 'ITEM', 'test:1', 'REQUEST', now()),
                ('00000000-0000-0000-0000-000000979503', 979500, 979500, 'ITEM', 'test:2', 'REQUEST', now());
            INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                opened_at, deadline, owner_kind, team_id)
            VALUES ('00000000-0000-0000-0000-000000979504', 1, 'REVIEW', gen_random_uuid(),
                    '00000000-0000-0000-0000-000000979502', 979500, 1, 'OPEN', now(), now(), 'PERSONAL', NULL),
                ('00000000-0000-0000-0000-000000979505', NULL, 'REVIEW', gen_random_uuid(),
                    '00000000-0000-0000-0000-000000979503', 979500, 1, 'OPEN', now(), now(), 'TEAM',
                    '00000000-0000-0000-0000-000000979501');
            INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
            VALUES ('00000000-0000-0000-0000-000000979506', 1, '00000000-0000-0000-0000-000000979504', 1,
                    'BACKGROUND', 'QUEUED', 0, 0, now(), now(), now(), 'PERSONAL', NULL, NULL),
                ('00000000-0000-0000-0000-000000979507', NULL, '00000000-0000-0000-0000-000000979505', 1,
                    'BACKGROUND', 'QUEUED', 0, 0, now(), now(), now(), 'TEAM', '00000000-0000-0000-0000-000000979501',
                    979500);
            INSERT INTO mentor_attempt_basis(attempt_id, account_id, owner_kind, team_id, workspace_id, recorded_at)
            VALUES ('00000000-0000-0000-0000-000000979506', 1, 'PERSONAL', NULL, NULL, now()),
                ('00000000-0000-0000-0000-000000979507', NULL, 'TEAM', '00000000-0000-0000-0000-000000979501', 979500,
                    now());
            INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, account_id, owner_kind, team_id, workspace_id,
                kind, ref_id, bounded)
            VALUES ('00000000-0000-0000-0000-000000979506', 1, 1, 'PERSONAL', NULL, NULL, 'RESULT', 'r1', false),
                ('00000000-0000-0000-0000-000000979507', 1, NULL, 'TEAM', '00000000-0000-0000-0000-000000979501',
                    979500, 'RESULT', 'r1', true);
            """;

    @Test
    void shouldRestoreThePreviousCatalogAndKeepAPersonsAttemptOnRollback() throws Exception {
        String name = "mentor_team_attempt_" + UUID.randomUUID().toString().replace("-", "");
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
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT id::text FROM mentor_attempt WHERE workspace_id = 979500 OR account_id = 1"))
                .as("a person's attempt stays, a team's attempt without an account goes")
                .containsExactly("00000000-0000-0000-0000-000000979506");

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
