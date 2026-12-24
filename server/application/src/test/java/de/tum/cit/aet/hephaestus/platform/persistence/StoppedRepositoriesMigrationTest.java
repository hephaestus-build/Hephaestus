package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Each stopped GitLab project moves from the settings of its connection into a row of its workspace. */
@Tag("database")
class StoppedRepositoriesMigrationTest {
    private static final String CHANGELOG = "-refactor-stopped-repositories.xml";

    /** Each stop as the settings name it: workspace, server, project and receipt. */
    private static final String STOPS_IN_SETTINGS = """
            SELECT concat_ws(' ', c.workspace_id, c.server_url, stopped.id,
                             c.config #>> ARRAY['projectExclusions', 'stopReceipts', stopped.id])
            FROM connection c CROSS JOIN LATERAL jsonb_array_elements_text(
                COALESCE(NULLIF(c.config #> '{projectExclusions,nativeIds}', 'null'), '[]')) AS stopped(id)
            ORDER BY 1
            """;

    private static final String STOPS = """
            SELECT concat_ws(' ', s.workspace_id, p.server_url, s.native_id, s.receipt)
            FROM stopped_repository s JOIN identity_provider p ON p.id = s.provider_id AND p.type = 'GITLAB'
            ORDER BY 1
            """;

    private static final String SETTINGS_WITHOUT_STOPS =
            "SELECT id || ' ' || (config - 'projectExclusions') FROM connection ORDER BY id";

    /** The schema of the previous release, with workspaces and two registered servers. */
    private static final TestDatabase BEFORE = before();

    private static TestDatabase before() {
        var database = PostgreSQLTestContainer.createDatabase("stopped_repositories_before");
        PostgreSQLTestContainer.applyDatabaseRoles("stopped_repositories_before");
        var owner = PostgreSQLTestContainer.asOwner(database);
        try {
            PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        } catch (Exception exception) {
            throw new IllegalStateException("The previous schema could not be installed", exception);
        }
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                SELECT id, 'stops-' || id, 'Stops', 'stops-' || id, 'ORG', 'ACTIVE'
                FROM generate_series(972901, 972909) AS id;
                INSERT INTO identity_provider (type, server_url)
                VALUES ('GITLAB', 'https://gitlab.example.test'), ('GITLAB', 'https://gitlab.example.test/'),
                       ('GITLAB', 'https://other.example.test');
                """);
        return database;
    }

    /** The conversion seed runs on each release an upgrade can start from: the starting schema, the last one, and this one. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldMoveEachSeededStopIntoItsOwnRow(String release) throws Exception {
        TestDatabase owner;
        if (release.equals("before")) {
            owner = copy();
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
        PracticeMigrationFixture.execute(owner, seed("stopped-repositories.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("stopped-repositories.expect.sql"));
    }

    @Test
    void shouldKeepEachStopInEveryFormThatAReleasedServerWrote() throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, server_url, origin,
                                        gitlab_group_id, config)
                SELECT stored.id, stored.id, 'GITLAB', '1', stored.state, stored.server, rtrim(stored.server, '/'),
                       stored.id, '{"mode": "GITLAB"}'::jsonb || stored.stops::jsonb
                FROM (VALUES
                    (972901, 'ACTIVE', 'https://gitlab.example.test', '{"projectExclusions":
                      {"nativeIds": [11, 12], "stopReceipts": {"11": "00000000-0000-4000-8000-000000000011"}}}'),
                    (972902, 'ACTIVE', 'https://gitlab.example.test/', '{"projectExclusions":
                      {"nativeIds": [11], "stopReceipts": {"11": "00000000-0000-4000-8000-000000000021"}}}'),
                    (972903, 'ACTIVE', 'https://gitlab.example.test', '{}'),
                    (972904, 'ACTIVE', 'https://gitlab.example.test', '{"projectExclusions": null}'),
                    (972905, 'ACTIVE', 'https://gitlab.example.test',
                      '{"projectExclusions": {"stopReceipts": null}}'),
                    (972906, 'UNINSTALLED', 'https://never-active.example.test',
                      '{"projectExclusions": {"nativeIds": [], "stopReceipts": {}}}'),
                    (972907, 'ACTIVE', 'https://gitlab.example.test',
                      '{"projectExclusions": {"nativeIds": [9223372036854775807]}}'),
                    (972908, 'UNINSTALLED', 'https://other.example.test', '{"projectExclusions":
                      {"nativeIds": [14], "stopReceipts": {"14": "00000000-0000-4000-8000-000000000014"}}}')
                ) AS stored(id, state, server, stops);
                """);
        var stopsBefore = PracticeMigrationFixture.column(owner, STOPS_IN_SETTINGS);
        assertThat(stopsBefore).hasSize(5);
        var settingsBefore = PracticeMigrationFixture.column(owner, SETTINGS_WITHOUT_STOPS);

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, STOPS)).isEqualTo(stopsBefore);
        assertThat(PracticeMigrationFixture.column(owner, SETTINGS_WITHOUT_STOPS))
                .as("every other setting")
                .isEqualTo(settingsBefore);
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT id FROM connection WHERE jsonb_exists(config, 'projectExclusions')"))
                .isEmpty();
        assertThat(PracticeMigrationFixture.column(
                        PostgreSQLTestContainer.asApplication(owner), "SELECT native_id FROM stopped_repository"))
                .as("the server reads no stop without its workspace")
                .isEmpty();

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(owner, STOPS_IN_SETTINGS)).isEqualTo(stopsBefore);
        assertThat(PracticeMigrationFixture.column(owner, SETTINGS_WITHOUT_STOPS))
                .isEqualTo(settingsBefore);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, """
                UPDATE connection SET config = config || '{"projectExclusions": {"nativeIds": [0]}}' WHERE id = 972903
                """))
                .hasStackTraceContaining("ck_connection_gitlab_native_ids");
        upgrade(owner);
        assertThat(PracticeMigrationFixture.column(owner, STOPS)).isEqualTo(stopsBefore);
    }

    /** {@code connections}: ID, state, server, day of the last change, and settings of the stops of workspace 972901. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            the active connection wins with its receipt | https://gitlab.example.test 11 00000000-0000-4000-8000-000000000001 | ACTIVE | 1 | {"nativeIds":[11],"stopReceipts":{"11":"00000000-0000-4000-8000-000000000001"}} | UNINSTALLED | 2 | {"nativeIds":[11],"stopReceipts":{"11":"00000000-0000-4000-8000-000000000002"}}
            the active connection wins without a receipt | https://gitlab.example.test 11 | ACTIVE | 1 | {"nativeIds":[11]} | UNINSTALLED | 2 | {"nativeIds":[11],"stopReceipts":{"11":"00000000-0000-4000-8000-000000000002"}}
            the later of two ended connections wins | https://gitlab.example.test 11 00000000-0000-4000-8000-000000000001 | UNINSTALLED | 2 | {"nativeIds":[11],"stopReceipts":{"11":"00000000-0000-4000-8000-000000000001"}} | UNINSTALLED | 1 | {"nativeIds":[11],"stopReceipts":{"11":"00000000-0000-4000-8000-000000000002"}}
            """)
    void shouldKeepTheStopOfOneConnectionWhenTwoOfTheSameServerNameTheProject(
            String rule,
            String expected,
            String firstState,
            int firstDay,
            String firstStops,
            String secondState,
            int secondDay,
            String secondStops)
            throws Exception {
        var owner = copy();
        connection(owner, 972911, firstState, "https://gitlab.example.test", firstDay, firstStops);
        connection(owner, 972912, secondState, "https://gitlab.example.test", secondDay, secondStops);

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, STOPS)).containsExactly("972901 " + expected);
    }

    @Test
    void shouldNotStopAMonitoredProjectForAnEndedConnectionToTheMonitoredServer() throws Exception {
        var owner = copy();
        connection(owner, 972911, "ACTIVE", "https://gitlab.example.test", 1, "{\"nativeIds\":[13]}");
        connection(owner, 972912, "UNINSTALLED", "https://gitlab.example.test", 2, "{\"nativeIds\":[11,12]}");
        // The monitored project 11 is on the server of the active connection. This one is another project.
        connection(owner, 972913, "UNINSTALLED", "https://other.example.test", 3, "{\"nativeIds\":[11]}");
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO repository_to_monitor (id, workspace_id, generated_paths, name_with_owner, native_id)
                VALUES (972911, 972901, '[]', 'group/monitored', 11), (972912, 972902, '[]', 'group/monitored', 12)
                """);

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, STOPS))
                .containsExactly(
                        "972901 https://gitlab.example.test 12",
                        "972901 https://gitlab.example.test 13",
                        "972901 https://other.example.test 11");
    }

    /** A monitor of a GitHub repository can have the number of a stopped GitLab project. */
    @Test
    void shouldKeepTheStopWhenTheWorkspaceMonitorsGitHubNow() throws Exception {
        var owner = copy();
        connection(owner, 972911, "UNINSTALLED", "https://gitlab.example.test", 1, "{\"nativeIds\":[11]}");
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, updated_at, server_url, origin,
                                        config)
                VALUES (972912, 972901, 'GITHUB', 'pat', 'ACTIVE', '2026-12-02 10:00:00+00', 'https://github.com',
                        'https://github.com', '{"mode": "GITHUB_PAT"}');
                INSERT INTO repository_to_monitor (id, workspace_id, generated_paths, name_with_owner, native_id)
                VALUES (972911, 972901, '[]', 'owner/monitored', 11)
                """);

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, STOPS))
                .containsExactly("972901 https://gitlab.example.test 11");
    }

    /** The two workspaces differ only in their status. A purge does not run again, so nothing would erase a new row. */
    @Test
    void shouldRemoveTheStopsOfAPurgedWorkspaceForGood() throws Exception {
        var owner = copy();
        String stops = "{\"nativeIds\":[11],\"stopReceipts\":{\"11\":\"00000000-0000-4000-8000-000000000001\"}}";
        connection(owner, 972911, "UNINSTALLED", "https://gitlab.example.test", 1, stops);
        connection(owner, 972912, "UNINSTALLED", "https://gitlab.example.test", 1, stops);
        PracticeMigrationFixture.execute(owner, """
                UPDATE connection SET workspace_id = 972902 WHERE id = 972912;
                UPDATE workspace SET status = 'PURGED' WHERE id = 972902
                """);
        String kept = "972901 https://gitlab.example.test 11 00000000-0000-4000-8000-000000000001";

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, STOPS)).containsExactly(kept);
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT id FROM connection WHERE jsonb_exists(config, 'projectExclusions')"))
                .isEmpty();

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(owner, STOPS_IN_SETTINGS)).containsExactly(kept);
    }

    /** No server can write or read these forms. The upgrade must not drop such a stop, so it changes nothing. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            a server that no activation registered | https://unknown.example.test | {"nativeIds":[11]}
            a receipt without its project          | https://gitlab.example.test  | {"nativeIds":[],"stopReceipts":{"11":"00000000-0000-4000-8000-000000000001"}}
            a receipt that is no UUID              | https://gitlab.example.test  | {"nativeIds":[11],"stopReceipts":{"11":"receipt"}}
            a project number with a fraction       | https://gitlab.example.test  | {"nativeIds":[11.5]}
            stops that are no object               | https://gitlab.example.test  | [11]
            """)
    void shouldChangeNothingWhenAStopHasAFormThatNoServerWrites(String form, String server, String stops)
            throws Exception {
        var owner = copy();
        connection(owner, 972911, "UNINSTALLED", server, 1, stops);
        String stored = "SELECT to_jsonb(c)::text FROM connection c UNION ALL SELECT count(*)::text"
                + " FROM databasechangelog UNION ALL SELECT to_regclass('public.stopped_repository')::text";
        var before = PracticeMigrationFixture.column(owner, stored);

        assertThatThrownBy(() -> upgrade(owner)).isNotNull();

        assertThat(PracticeMigrationFixture.column(owner, stored)).isEqualTo(before);
    }

    private static void connection(TestDatabase owner, long id, String state, String server, int day, String stops) {
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, updated_at, server_url, origin,
                                        gitlab_group_id, config)
                VALUES (%1$d, 972901, 'GITLAB', '%1$d', '%2$s', '2026-12-0%3$d 10:00:00+00', '%4$s', '%4$s', 1,
                        '{"mode": "GITLAB", "projectExclusions": %5$s}')
                """.formatted(id, state, day, server, stops));
    }

    private static void upgrade(TestDatabase owner) throws Exception {
        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static String name() {
        return "stopped_repositories_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static TestDatabase copy() {
        return PostgreSQLTestContainer.asOwner(TestDatabaseCleanup.copyDatabase(name(), BEFORE));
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
                StoppedRepositoriesMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
