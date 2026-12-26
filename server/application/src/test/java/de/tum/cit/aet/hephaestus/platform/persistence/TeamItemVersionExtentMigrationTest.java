package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * A version from before the upgrade has no extent and never gets one, because nobody knows it. The rollback restores the
 * earlier guard and keeps each version, without its extent.
 */
@Tag("database")
class TeamItemVersionExtentMigrationTest {
    private static final String CHANGELOG = "-feat-team-board-extent.xml";
    private static final String CONTEXT = "prod";
    private static final String EARLIER = "00000000-0000-0000-0000-000000980811";
    private static final String WHOLE = "00000000-0000-0000-0000-000000980812";

    /** What the changelog changes: the column, its check and the guard's body. */
    private static final String CATALOG = """
            SELECT line FROM (
                SELECT 'column ' || column_name || ' ' || data_type || ' ' || is_nullable AS line
                FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'team_item_version'
                UNION ALL
                SELECT 'constraint ' || conname || ' ' || convalidated || ' ' || pg_get_constraintdef(oid)
                FROM pg_constraint WHERE conrelid = 'public.team_item_version'::regclass
                UNION ALL
                SELECT 'function ' || pg_get_functiondef('public.guard_team_item_version()'::regprocedure)
            ) catalog ORDER BY line
            """;

    private static final String ROWS = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (980800, 'version-extent', 'Version extent', 'version-extent', 'ORG', 'ACTIVE');
            INSERT INTO account(id, display_name) VALUES (980801, 'Student');
            INSERT INTO membership(workspace_id, account_id, role) VALUES (980800, 980801, 'MEMBER');
            INSERT INTO project_team(id, workspace_id, name, created_at)
            VALUES ('00000000-0000-0000-0000-000000980802', 980800, 'Cups', now());
            INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)
            VALUES (gen_random_uuid(), 980800, '00000000-0000-0000-0000-000000980802', 980801, now());
            INSERT INTO team_item(id, workspace_id, team_id, kind, created_at) OVERRIDING SYSTEM VALUE
            VALUES (980803, 980800, '00000000-0000-0000-0000-000000980802', 'team.board', now());
            """;

    @Test
    void shouldLeaveEarlierVersionsWithoutAnExtentAndRestoreTheEarlierGuardOnRollback() throws Exception {
        String name = "version_extent_" + UUID.randomUUID().toString().replace("-", "");
        var created = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var database = PostgreSQLTestContainer.asOwner(created);
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        List<@Nullable String> before = PracticeMigrationFixture.column(database, CATALOG);
        PracticeMigrationFixture.execute(database, ROWS);
        version(database, EARLIER, 1, "", "");

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));

        List<@Nullable String> after = PracticeMigrationFixture.column(database, CATALOG);
        assertThat(after).as("the catalog sees the change sets").isNotEqualTo(before);
        version(database, WHOLE, 2, ", extent", ", 'WHOLE_PAGE'");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT coalesce(extent, '-') FROM team_item_version WHERE workspace_id = 980800 ORDER BY id"))
                .containsExactly("-", "WHOLE_PAGE");
        assertThatThrownBy(() -> change(database, EARLIER, "extent = 'WHOLE_PAGE'"))
                .hasMessageContaining("a team item version is immutable and ends once");
        assertThatThrownBy(
                        () -> version(database, "00000000-0000-0000-0000-000000980813", 3, ", extent", ", 'NOT_KNOWN'"))
                .hasMessageContaining("ck_team_item_version_extent");

        liquibase(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG));

        assertThat(PracticeMigrationFixture.column(database, CATALOG)).containsExactlyElementsOf(before);
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT id::text FROM team_item_version WHERE workspace_id = 980800 ORDER BY id"))
                .containsExactly(EARLIER, WHOLE);
        assertThatThrownBy(() -> change(database, WHOLE, "sequence_number = 9"))
                .hasMessageContaining("a team item version is immutable and ends once");
        change(database, WHOLE, "state = 'WITHDRAWN', title = NULL");

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(database, CATALOG)).containsExactlyElementsOf(after);
    }

    /** A version with its snapshot, in one transaction as a submission writes them. */
    private static void version(TestDatabase database, String version, int sequence, String column, String value) {
        PracticeMigrationFixture.execute(database, """
                BEGIN;
                INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,
                    request_key, state, expires_at, title%3$s)
                VALUES ('%1$s', 980800, 980803, %2$d, 980801, now(), gen_random_uuid(), 'AVAILABLE',
                        now() + interval '30 days', 'Cup return'%4$s);
                INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,
                    media_type, content_sha256, source_how, limitations)
                VALUES (gen_random_uuid(), 980800, '%1$s', 'board', 'MAIN', 'PLUGIN_CAPTURE', 'board'::bytea,
                        'application/json', encode(sha256('board'::bytea), 'hex'), 'MEMBER_SUPPLIED', '[]');
                COMMIT;
                """.formatted(version, sequence, column, value));
    }

    private static void change(TestDatabase database, String version, String change) {
        PracticeMigrationFixture.execute(
                database, "UPDATE team_item_version SET " + change + " WHERE id = '" + version + "'");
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
