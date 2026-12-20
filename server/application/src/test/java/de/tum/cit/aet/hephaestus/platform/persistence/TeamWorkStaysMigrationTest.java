package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.List;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Submitted team work stays with the team: a leave deletes only the member's notes, and a version may lose its
 * submitter. The rollback restores the earlier rules and ends each version without a submitter as an erasure did.
 */
@Tag("database")
class TeamWorkStaysMigrationTest {
    private static final String CHANGELOG = "-feat-lf-team-work-stays.xml";
    private static final String CONTEXT = "prod";
    private static final String KEPT = "00000000-0000-0000-0000-000000979611";
    private static final String WITHDRAWN = "00000000-0000-0000-0000-000000979612";

    /** The rules that the changelog changes. */
    private static final String CATALOG = """
            SELECT line FROM (
                SELECT 'constraint ' || conname || ' ' || pg_get_constraintdef(oid) AS line
                FROM pg_constraint WHERE conname = 'ck_team_item_version_submitter'
                UNION ALL
                SELECT 'trigger ' || tgname FROM pg_trigger
                WHERE tgrelid = 'public.project_team_member'::regclass AND NOT tgisinternal
                UNION ALL
                SELECT 'function ' || pg_get_functiondef(p.oid) FROM pg_proc p
                WHERE p.pronamespace = 'public'::regnamespace AND p.proname IN ('end_project_team_memberships',
                    'guard_team_item_version', 'withdraw_departed_team_member_versions',
                    'delete_departed_team_member_notes')
                UNION ALL
                SELECT 'comment ' || obj_description('public.lock_team_redaction()'::regprocedure, 'pg_proc')
            ) catalog ORDER BY line
            """;

    private static final String ROWS = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979600, 'team-work-stays', 'Team work stays', 'team-work-stays', 'ORG', 'ACTIVE');
            INSERT INTO account(id, display_name) VALUES (979601, 'Student');
            INSERT INTO membership(workspace_id, account_id, role) VALUES (979600, 979601, 'MEMBER');
            INSERT INTO project_team(id, workspace_id, name, created_at)
            VALUES ('00000000-0000-0000-0000-000000979602', 979600, 'Cups', now());
            INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)
            VALUES (gen_random_uuid(), 979600, '00000000-0000-0000-0000-000000979602', 979601, now());
            INSERT INTO team_item(id, workspace_id, team_id, kind, created_at) OVERRIDING SYSTEM VALUE
            VALUES (979603, 979600, '00000000-0000-0000-0000-000000979602', 'team.board', now());
            BEGIN;
            INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,
                request_key, state, expires_at, title)
            VALUES ('%1$s', 979600, 979603, 1, 979601, now(), gen_random_uuid(), 'AVAILABLE',
                    now() + interval '30 days', 'Cup return'),
                ('%2$s', 979600, 979603, 2, 979601, now(), gen_random_uuid(), 'AVAILABLE',
                    now() + interval '30 days', 'Cup return');
            INSERT INTO team_context(id, workspace_id, version_id, text, shared_with_review)
            VALUES (gen_random_uuid(), 979600, '%1$s', 'Why we chose this', false),
                (gen_random_uuid(), 979600, '%2$s', 'Why we chose this', false);
            COMMIT;
            """.formatted(KEPT, WITHDRAWN);

    @Test
    void shouldKeepTheWorkOfAMemberWhoLeavesAndEndItAsErasedOnRollback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("team_work_stays");
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        List<@Nullable String> before = PracticeMigrationFixture.column(database, CATALOG);

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        List<@Nullable String> after = PracticeMigrationFixture.column(database, CATALOG);
        assertThat(after).as("the catalog sees the change sets").isNotEqualTo(before);
        PracticeMigrationFixture.execute(database, ROWS);

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, "UPDATE team_item_version SET submitted_by = NULL WHERE id = '" + KEPT + "'"))
                .as("the submitter stays while the note stands")
                .hasMessageContaining("loses its submitter only after its note");
        PracticeMigrationFixture.execute(
                database,
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = '" + WITHDRAWN + "'");
        PracticeMigrationFixture.execute(database, "DELETE FROM project_team_member WHERE account_id = 979601");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT state FROM team_item_version WHERE id = '" + KEPT + "'"))
                .as("the leave keeps the version")
                .containsExactly("AVAILABLE");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT count(*)::text FROM team_context WHERE workspace_id = 979600"))
                .as("the leave deletes the note")
                .containsExactly("0");
        PracticeMigrationFixture.execute(
                database, "UPDATE team_item_version SET submitted_by = NULL WHERE workspace_id = 979600");

        liquibase(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG));

        assertThat(PracticeMigrationFixture.column(database, CATALOG)).containsExactlyElementsOf(before);
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT state || '/' || coalesce(title, '-') FROM team_item_version"
                                + " WHERE workspace_id = 979600 ORDER BY id"))
                .as("the earlier rule ends each version without a submitter as an erasure did")
                .containsExactly("ERASED/-", "ERASED/-");

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(database, CATALOG)).containsExactlyElementsOf(after);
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
