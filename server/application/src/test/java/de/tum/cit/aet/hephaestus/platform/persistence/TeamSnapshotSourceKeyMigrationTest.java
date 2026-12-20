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
 * A snapshot from before the upgrade has no source key and never gets one. The rollback restores the earlier guard and
 * keeps each snapshot, without its key.
 */
@Tag("database")
class TeamSnapshotSourceKeyMigrationTest {
    private static final String CHANGELOG = "-feat-team-snapshot-source-key.xml";
    private static final String CONTEXT = "prod";
    private static final String EARLIER = "00000000-0000-0000-0000-000000979811";
    private static final String KEYED = "00000000-0000-0000-0000-000000979812";
    private static final String KEY = "00000000-0000-0000-0000-000000979821";

    /** What the changelog changes: the column and the guard's body. */
    private static final String CATALOG = """
            SELECT line FROM (
                SELECT 'column ' || column_name || ' ' || data_type || ' ' || is_nullable AS line
                FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'team_snapshot'
                UNION ALL
                SELECT 'function ' || pg_get_functiondef('public.guard_team_snapshot()'::regprocedure)
            ) catalog ORDER BY line
            """;

    private static final String ROWS = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979800, 'snapshot-source-key', 'Snapshot source key', 'snapshot-source-key', 'ORG', 'ACTIVE');
            INSERT INTO account(id, display_name) VALUES (979801, 'Student');
            INSERT INTO membership(workspace_id, account_id, role) VALUES (979800, 979801, 'MEMBER');
            INSERT INTO project_team(id, workspace_id, name, created_at)
            VALUES ('00000000-0000-0000-0000-000000979802', 979800, 'Cups', now());
            INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)
            VALUES (gen_random_uuid(), 979800, '00000000-0000-0000-0000-000000979802', 979801, now());
            INSERT INTO team_item(id, workspace_id, team_id, kind, created_at) OVERRIDING SYSTEM VALUE
            VALUES (979803, 979800, '00000000-0000-0000-0000-000000979802', 'team.board', now());
            """;

    @Test
    void shouldLeaveEarlierSnapshotsWithoutAKeyAndRestoreTheEarlierGuardOnRollback() throws Exception {
        String name = "snapshot_source_key_" + UUID.randomUUID().toString().replace("-", "");
        var created = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var database = PostgreSQLTestContainer.asOwner(created);
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        List<@Nullable String> before = PracticeMigrationFixture.column(database, CATALOG);
        PracticeMigrationFixture.execute(database, ROWS);
        snapshot(database, EARLIER, 1, "", "");

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));

        List<@Nullable String> after = PracticeMigrationFixture.column(database, CATALOG);
        assertThat(after).as("the catalog sees the change sets").isNotEqualTo(before);
        snapshot(database, KEYED, 2, ", source_key", ", '" + KEY + "'");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT coalesce(source_key::text, '-') FROM team_snapshot WHERE workspace_id = 979800"
                                + " ORDER BY version_id"))
                .containsExactly("-", KEY);
        assertThatThrownBy(() -> change(database, EARLIER, "source_key = '" + KEY + "'"))
                .hasMessageContaining("only its live link and its source key can be removed");

        liquibase(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG));

        assertThat(PracticeMigrationFixture.column(database, CATALOG)).containsExactlyElementsOf(before);
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT version_id::text FROM team_snapshot WHERE workspace_id = 979800 ORDER BY version_id"))
                .containsExactly(EARLIER, KEYED);
        assertThatThrownBy(() -> change(database, KEYED, "snapshot_key = 'other'"))
                .hasMessageContaining("only its live link can be removed");
        change(database, KEYED, "live_link = NULL");

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(database, CATALOG)).containsExactlyElementsOf(after);
    }

    /** A version with its snapshot, in one transaction as a submission writes them. */
    private static void snapshot(TestDatabase database, String version, int sequence, String column, String value) {
        PracticeMigrationFixture.execute(database, """
                BEGIN;
                INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,
                    request_key, state, expires_at, title)
                VALUES ('%1$s', 979800, 979803, %2$d, 979801, now(), gen_random_uuid(), 'AVAILABLE',
                        now() + interval '30 days', 'Cup return');
                INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,
                    media_type, content_sha256, source_how, live_link, limitations%3$s)
                VALUES (gen_random_uuid(), 979800, '%1$s', 'board', 'MAIN', 'PLUGIN_CAPTURE', 'board'::bytea,
                        'application/json', encode(sha256('board'::bytea), 'hex'), 'MEMBER_SUPPLIED',
                        'https://example.org/board', '[]'%4$s);
                COMMIT;
                """.formatted(version, sequence, column, value));
    }

    private static void change(TestDatabase database, String version, String change) {
        PracticeMigrationFixture.execute(
                database, "UPDATE team_snapshot SET " + change + " WHERE version_id = '" + version + "'");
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
