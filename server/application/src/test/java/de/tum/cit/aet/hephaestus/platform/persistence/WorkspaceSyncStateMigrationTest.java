package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The selection of repositories and the sync times of a workspace move to their own table. */
@Tag("database")
class WorkspaceSyncStateMigrationTest {
    private static final String CHANGELOG = "-refactor-workspace-sync-state.xml";

    private static final String STORED = """
            SELECT concat_ws(' ', %1$s, COALESCE(repository_selection, '-'), COALESCE(extract(day FROM teams_synced_at AT TIME ZONE 'UTC')::text, '-'),
                COALESCE(extract(day FROM sub_issues_synced_at AT TIME ZONE 'UTC')::text, '-'),
                COALESCE(extract(day FROM issue_types_synced_at AT TIME ZONE 'UTC')::text, '-'),
                COALESCE(extract(day FROM issue_dependencies_synced_at AT TIME ZONE 'UTC')::text, '-'))
            FROM %2$s ORDER BY %1$s
            """;

    private static final String IN_WORKSPACES = STORED.formatted("id", "workspace");

    private static final String IN_ITS_TABLE = STORED.formatted("workspace_id", "workspace_sync_state");

    /** The repositories that an admin excluded. A workspace that follows every repository must not get them back. */
    private static final String EXCLUDED =
            "SELECT concat_ws(' ', workspace_id, native_id) FROM stopped_repository ORDER BY 1";

    /** The schema before the table. */
    private static final TestDatabase BEFORE = before();

    private static TestDatabase before() {
        String name = "workspace_sync_state_before";
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        try {
            PracticeMigrationFixture.upgradeBefore(PostgreSQLTestContainer.asOwner(database), "prod", CHANGELOG);
        } catch (Exception exception) {
            throw new IllegalStateException("The previous schema could not be installed", exception);
        }
        return database;
    }

    /** The seed runs on each release an upgrade can start from: the starting schema, the last one, and this one. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldKeepWhatEachSeededWorkspaceStored(String release) throws Exception {
        TestDatabase owner;
        if (release.equals("before")) {
            owner = copy(BEFORE);
        } else {
            String name = name();
            var database = PostgreSQLTestContainer.createDatabase(name);
            PostgreSQLTestContainer.applyDatabaseRoles(name);
            owner = PostgreSQLTestContainer.asOwner(database);
            if (release.equals("baseline")) {
                try (var liquibase = liquibase(owner)) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            } else {
                PostgreSQLTestContainer.migrateDatabase(owner, "prod");
            }
        }
        PracticeMigrationFixture.execute(owner, seed("workspace-sync-state.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("workspace-sync-state.expect.sql"));
    }

    @Test
    void shouldMoveWhatEachWorkspaceStoredAndGiveItBackOnARollback() throws Exception {
        var owner = copy(BEFORE);
        workspaces(owner);
        var before = PracticeMigrationFixture.column(owner, IN_WORKSPACES);
        assertThat(before)
                .containsExactly(
                        "979941 SELECTED 10 11 12 13",
                        "979942 ALL - - - -",
                        "979943 - - - - 14",
                        "979944 - - - - -",
                        "979945 SELECTED 15 - - -");
        var excluded = PracticeMigrationFixture.column(owner, EXCLUDED);
        assertThat(excluded).containsExactly("979941 701", "979942 702");

        upgrade(owner, CHANGELOG);

        var moved = List.of("979941 SELECTED 10 11 12 13", "979942 ALL - - - -", "979943 - - - - 14");
        assertThat(PracticeMigrationFixture.column(owner, IN_ITS_TABLE))
                .as("a workspace that stored nothing and a purged one get no row")
                .isEqualTo(moved);
        assertThat(PracticeMigrationFixture.column(owner, EXCLUDED)).isEqualTo(excluded);
        assertThat(PracticeMigrationFixture.column(
                        PostgreSQLTestContainer.asApplication(owner), "SELECT workspace_id FROM workspace_sync_state"))
                .as("the server reads no row without its workspace")
                .isEmpty();
        assertThat(PracticeMigrationFixture.column(
                        bound(owner, "-c%20hephaestus.owner_workspace=979942"),
                        "SELECT workspace_id FROM workspace_sync_state"))
                .containsExactly("979942");

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(owner, IN_WORKSPACES))
                .containsExactly(
                        "979941 SELECTED 10 11 12 13",
                        "979942 ALL - - - -",
                        "979943 - - - - 14",
                        "979944 - - - - -",
                        "979945 - - - - -");
        assertThat(PracticeMigrationFixture.column(owner, "SELECT count(users_synced_at) FROM workspace"))
                .containsExactly("0");
        assertThat(PracticeMigrationFixture.column(owner, EXCLUDED)).isEqualTo(excluded);
        upgrade(owner, CHANGELOG);
        assertThat(PracticeMigrationFixture.column(owner, IN_ITS_TABLE)).isEqualTo(moved);
    }

    /** The rule that skips one row stands for any way in which a workspace could be left out. */
    @Test
    void shouldStopWhenAWorkspaceGotNoRow() throws Exception {
        var owner = copy(BEFORE);
        workspaces(owner);
        // Only a superuser can create an event trigger.
        var administrator = PostgreSQLTestContainer.administrator();
        PracticeMigrationFixture.execute(
                new TestDatabase(owner.jdbcUrl(), administrator.username(), administrator.password()), """
                CREATE FUNCTION public.leave_one_out() RETURNS event_trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF to_regclass('public.workspace_sync_state') IS NOT NULL THEN
                        CREATE RULE leave_one_out AS ON INSERT TO public.workspace_sync_state
                            WHERE NEW.workspace_id = 979943 DO INSTEAD NOTHING;
                    END IF;
                END $$;
                CREATE EVENT TRIGGER leave_one_out ON ddl_command_end WHEN TAG IN ('CREATE TABLE')
                    EXECUTE FUNCTION public.leave_one_out()
                """);

        assertThatThrownBy(() -> upgrade(owner, CHANGELOG))
                .hasStackTraceContaining("1 workspaces lost their selection of repositories or the time of a sync");

        assertThat(PracticeMigrationFixture.column(owner, IN_WORKSPACES)).contains("979943 - - - - 14");
    }

    /** Whoever deletes an unclaimed team is bound to one workspace at most, and asks about all that can claim it. */
    @Test
    void shouldSayWhetherAnyOfTheWorkspacesStillAwaitsATeamSync() throws Exception {
        var owner = copy(BEFORE);
        workspaces(owner);
        upgrade(owner, CHANGELOG);

        for (String binding : List.of("", "-c%20hephaestus.owner_workspace=979942")) {
            var session = bound(owner, binding);
            assertThat(awaits(session, "979941", "2026-12-09T00:00Z"))
                    .as("it synced its teams later")
                    .containsExactly("f");
            assertThat(awaits(session, "979941", "2026-12-10T00:00Z"))
                    .as("it synced its teams at that time and not after it")
                    .containsExactly("t");
            assertThat(awaits(session, "979941,979942", "2026-12-09T00:00Z"))
                    .as("one of them never synced its teams")
                    .containsExactly("t");
            assertThat(awaits(session, "979944", "2026-12-09T00:00Z"))
                    .as("it stored nothing")
                    .containsExactly("t");
            assertThat(awaits(session, "", "2026-12-09T00:00Z"))
                    .as("nobody can claim the team")
                    .containsExactly("f");
        }
    }

    private static List<@Nullable String> awaits(TestDatabase session, String workspaces, String since) {
        return PracticeMigrationFixture.column(
                session, "SELECT any_workspace_awaits_team_sync('{" + workspaces + "}', '" + since + "')");
    }

    private static void workspaces(TestDatabase owner) {
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status, repository_selection,
                                       teams_synced_at, sub_issues_synced_at, issue_types_synced_at,
                                       issue_dependencies_synced_at, users_synced_at)
                VALUES (979941, 'all-stored', 'All', 'all-stored', 'ORG', 'ACTIVE', 'SELECTED',
                        '2026-12-10T00:00Z', '2026-12-11T00:00Z', '2026-12-12T00:00Z', '2026-12-13T00:00Z', now()),
                       (979942, 'selection', 'Selection', 'selection', 'ORG', 'ACTIVE', 'ALL', NULL, NULL, NULL, NULL, NULL),
                       (979943, 'one-time', 'Time', 'one-time', 'ORG', 'SUSPENDED', NULL,
                        NULL, NULL, NULL, '2026-12-14T00:00Z', NULL),
                       (979944, 'nothing', 'Nothing', 'nothing', 'ORG', 'ACTIVE', NULL, NULL, NULL, NULL, NULL, now()),
                       (979945, 'purged', 'Purged', 'purged', 'ORG', 'PURGED', 'SELECTED',
                        '2026-12-15T00:00Z', NULL, NULL, NULL, NULL);
                INSERT INTO identity_provider (type, server_url) VALUES ('GITLAB', 'https://gitlab.example.test')
                ON CONFLICT (type, server_url) DO NOTHING;
                INSERT INTO stopped_repository (workspace_id, provider_id, native_id)
                SELECT stop.workspace_id, p.id, stop.native_id
                FROM (VALUES (979941, 701), (979942, 702)) AS stop(workspace_id, native_id)
                JOIN identity_provider p ON p.type = 'GITLAB' AND p.server_url = 'https://gitlab.example.test'
                """);
    }

    /** The application role with the options that bind its session. */
    private static TestDatabase bound(TestDatabase owner, String options) {
        var application = PostgreSQLTestContainer.asApplication(owner);
        return new TestDatabase(
                application.jdbcUrl() + (options.isEmpty() ? "" : "?options=" + options),
                application.username(),
                application.password());
    }

    private static void upgrade(TestDatabase owner, String changelog) throws Exception {
        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", changelog);
        }
    }

    private static String name() {
        return "workspace_sync_state_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static TestDatabase copy(TestDatabase before) {
        return PostgreSQLTestContainer.asOwner(TestDatabaseCleanup.copyDatabase(name(), before));
    }

    private static Liquibase liquibase(TestDatabase owner) throws Exception {
        var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String seed(String name) throws Exception {
        try (var input = Objects.requireNonNull(
                WorkspaceSyncStateMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
