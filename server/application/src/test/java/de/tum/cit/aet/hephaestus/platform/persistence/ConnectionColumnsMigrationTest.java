package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import javax.xml.parsers.DocumentBuilderFactory;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * The address, the provider IDs and the webhooks of a connection move out of its settings. The generation of the
 * Slack guard and the time of the last activation move onto it.
 */
@Tag("database")
class ConnectionColumnsMigrationTest {
    private static final String CHANGELOG = "-fix-connection-columns.xml";

    /** The statement that an operator runs after the upgrade: it lists each connection that is still in the old shape. */
    private static final String OLD_SHAPE = """
            SELECT c.id FROM public.connection AS c
            WHERE jsonb_exists_any(c.config, ARRAY['type', 'serverUrl', 'installationId', 'appId', 'gitlabGroupId',
                'teamId', 'gitlabWebhookId', 'projectHooks', 'webhookOwnershipHash', 'webhookOwnershipMarker',
                'webhookSubscriptionId', 'webhookRoute'])
            ORDER BY c.id
            """;

    /** The schema of the previous release, with one workspace for each connection that a test writes. */
    private static final TestDatabase BEFORE = before();

    /** The starting schema (v1.0.0-rc.31), the oldest one an upgrade can start from, with the same workspaces. */
    private static final TestDatabase BASELINE = baseline();

    private static TestDatabase before() {
        var database = PostgreSQLTestContainer.createDatabase("connection_columns_before");
        PostgreSQLTestContainer.applyDatabaseRoles("connection_columns_before");
        var owner = PostgreSQLTestContainer.asOwner(database);
        try {
            PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        } catch (Exception exception) {
            throw new IllegalStateException("The previous schema could not be installed", exception);
        }
        addWorkspaces(owner);
        return database;
    }

    private static TestDatabase baseline() {
        var database = PostgreSQLTestContainer.createDatabase("connection_columns_baseline");
        PostgreSQLTestContainer.applyDatabaseRoles("connection_columns_baseline");
        var owner = PostgreSQLTestContainer.asOwner(database);
        try (var connection = connect(owner);
                var liquibase = liquibase(connection)) {
            liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
        } catch (Exception exception) {
            throw new IllegalStateException("The baseline schema could not be installed", exception);
        }
        addWorkspaces(owner);
        return database;
    }

    private static void addWorkspaces(TestDatabase owner) {
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                SELECT id, 'columns-' || id, 'Columns', 'columns-' || id, 'ORG', 'ACTIVE'
                FROM generate_series(971901, 971909) AS id
                """);
    }

    /**
     * The conversion seed runs on each release an upgrade can start from: the starting schema (v1.0.0-rc.31), a later release
     * before this change set, and a release that already has it. Its first connection has a refused token and a group
     * webhook without an ownership hash. Its last one is active and stores the App ID 0, which arrives as no App ID.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldMoveEachValueIntoItsColumnAndEachWebhookIntoOneRow(String release) throws Exception {
        var owner = release.equals("baseline") ? copyOfBaseline() : copy();
        if (release.equals("after")) {
            PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(owner, seed("connection-columns.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("connection-columns.expect.sql"));
        assertThat(PracticeMigrationFixture.column(owner, OLD_SHAPE)).isEmpty();
    }

    /**
     * The upgrade guide has a query for the operator, and it runs before the upgrade. Of the seven connections of the
     * seed, only three have recorded a webhook, and GitLab refuses the token of one.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before"})
    void shouldCountTheConnectionsWithARecordedWebhookAsTheUpgradeGuideDoes(String release) throws Exception {
        var owner = release.equals("baseline") ? copyOfBaseline() : copy();
        PracticeMigrationFixture.execute(owner, seed("connection-columns.seed.sql"));
        PracticeMigrationFixture.execute(owner, "UPDATE connection SET state = 'ACTIVE' WHERE id = 971803");

        assertThat(runAsInTheGuide(owner))
                .containsExactly(
                        "GITLAB ACTIVE ACTIVE t 1", "GITLAB UNINSTALLED ACTIVE f 1", "OUTLINE ACTIVE ACTIVE f 1");
    }

    /** Runs the whole text that the guide gives to psql, with the role that it uses. */
    private static List<String> runAsInTheGuide(TestDatabase database) throws Exception {
        String guide = Files.readString(Path.of("../../docs/admin/upgrade.mdx"));
        String section = guide.substring(guide.indexOf("[#recorded-webhooks]"));
        String start = "<<'SQL'\n";
        int from = section.indexOf(start) + start.length();
        var administrator = PostgreSQLTestContainer.administrator();
        var rows = new ArrayList<String>();
        try (var connection = DriverManager.getConnection(
                        database.jdbcUrl(), administrator.username(), administrator.password());
                var statement = connection.createStatement()) {
            boolean result = statement.execute(section.substring(from, section.indexOf("\nSQL\n", from)));
            while (result || statement.getUpdateCount() != -1) {
                if (result) {
                    try (var row = statement.getResultSet()) {
                        while (row.next()) {
                            rows.add(String.join(
                                    " ",
                                    row.getString("kind"),
                                    row.getString("state"),
                                    row.getString("workspace"),
                                    row.getString("token_refused"),
                                    row.getString("connections")));
                        }
                    }
                }
                result = statement.getMoreResults();
            }
        }
        return rows;
    }

    @Test
    void shouldKeepTheLastActivationAndTheGenerationOfTheSlackGuard() throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, config)
                VALUES (971901, 971901, 'SLACK', 'T1', 'ACTIVE', '{"type":"SLACK","teamId":"T1"}'),
                       (971902, 971902, 'SLACK', 'T2', 'UNINSTALLED', '{"type":"SLACK"}');
                UPDATE connection SET credentials_generation = credentials_generation + 1 WHERE id = 971901;
                UPDATE connection SET lifecycle_generation = lifecycle_generation + 1 WHERE id = 971901;
                INSERT INTO connection_audit
                    (connection_id, workspace_id, event_type, correlation_id, from_state, to_state, actor_kind, occurred_at)
                VALUES (971901, 971901, 'INITIATE', '1', NULL, 'ACTIVE', 'SYSTEM', '2026-11-01 10:00:00+00'),
                       (971901, 971901, 'RESUME', '2', 'SUSPENDED', 'ACTIVE', 'SYSTEM', '2026-11-03 10:00:00.123456+00'),
                       (971901, 971901, 'ROTATE', '3', 'ACTIVE', 'ACTIVE', 'SYSTEM', '2026-11-04 10:00:00+00'),
                       (971901, 971901, 'SUSPEND', '4', 'ACTIVE', 'SUSPENDED', 'SYSTEM', '2026-11-05 10:00:00+00');
                """);
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT generation FROM slack_binding_guard WHERE connection_id IN (971901, 971902)"
                                + " ORDER BY connection_id"))
                .containsExactly("3", "1");
        assertThat(PracticeMigrationFixture.column(owner, OLD_SHAPE)).contains("971901", "971902");

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws(' ', binding_generation, slack_team_id, version,
                    to_char(activated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.US'))
                FROM connection WHERE id IN (971901, 971902) ORDER BY id
                """))
                .containsExactly("3 T1 1 2026-11-03 10:00:00.123456", "1 1");
        assertThat(PracticeMigrationFixture.column(owner, OLD_SHAPE)).isEmpty();

        // The triggers continue from that generation. A key rotation leaves it.
        var app = PostgreSQLTestContainer.asApplication(owner);
        PracticeMigrationFixture.execute(app, "UPDATE connection SET credentials_key_version = 2 WHERE id = 971901");
        assertThat(generation(owner)).isEqualTo("3");
        PracticeMigrationFixture.execute(
                app, "UPDATE connection SET credentials_generation = credentials_generation + 1 WHERE id = 971901");
        assertThat(generation(owner)).isEqualTo("4");
        PracticeMigrationFixture.execute(app, "UPDATE workspace SET status = 'SUSPENDED' WHERE id = 971901");
        assertThat(generation(owner)).isEqualTo("5");
    }

    @Test
    void shouldLeaveTheProofsOfTheReadersAloneAndEndThemWhenTheServerChanges() throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, config)
                VALUES (971901, 971901, 'GITLAB', '1', 'ACTIVE',
                        '{"type":"GITLAB","serverUrl":"https://gitlab.com","gitlabGroupId":1,"gitlabWebhookId":5}');
                INSERT INTO repository_to_monitor (id, workspace_id, generated_paths, name_with_owner, native_id,
                                                   proof_generation)
                VALUES (971901, 971901, '[]', 'group/project', 42, 7);
                """);
        String generation = "SELECT proof_generation FROM repository_to_monitor WHERE id = 971901";
        var proofBefore = PracticeMigrationFixture.column(owner, generation);

        upgrade(owner);

        assertThat(PracticeMigrationFixture.column(owner, generation)).isEqualTo(proofBefore);
        PracticeMigrationFixture.execute(owner, "UPDATE connection SET display_name = 'Renamed' WHERE id = 971901");
        assertThat(PracticeMigrationFixture.column(owner, generation)).isEqualTo(proofBefore);
        PracticeMigrationFixture.execute(owner, """
                UPDATE connection SET server_url = 'https://gitlab.example.test', origin = 'https://gitlab.example.test'
                WHERE id = 971901
                """);
        assertThat(PracticeMigrationFixture.column(owner, generation)).isNotEqualTo(proofBefore);
    }

    @ParameterizedTest(name = "{0}: {3}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            the connection type belongs to the provider | GITHUB  | ACTIVE  | {"type":"GITLAB","serverUrl":"https://secret.test"}
            the connection type belongs to the provider | SLACK   | PENDING | {}
            the server address is a URL                 | GITLAB  | ACTIVE  | {"type":"GITLAB","serverUrl":"secret.test","gitlabGroupId":1}
            the server address is a URL                 | SLACK   | PENDING | {"type":"SLACK","serverUrl":"https://secret.test"}
            no field of another provider is set         | SLACK   | PENDING | {"type":"SLACK","gitlabWebhookId":5}
            no field of another provider is set         | GITHUB  | PENDING | {"type":"GITHUB_PAT","serverUrl":"https://secret.test","teamId":"T1"}
            each provider ID is a positive number       | GITHUB  | PENDING | {"type":"GITHUB_APP","serverUrl":"https://secret.test","installationId":-1}
            each provider ID is a positive number       | GITHUB  | PENDING | {"type":"GITHUB_APP","serverUrl":"https://secret.test","installationId":7,"appId":-1}
            each provider ID is a positive number       | GITLAB  | ACTIVE  | {"type":"GITLAB","serverUrl":"https://secret.test","gitlabGroupId":1,"gitlabWebhookId":"5a"}
            an active Slack connection names its team   | SLACK   | ACTIVE  | {"type":"SLACK","teamId":null}
            the GitLab webhooks are one group webhook   | GITLAB  | ACTIVE  | {"type":"GITLAB","serverUrl":"https://secret.test","gitlabGroupId":1,"projectHooks":{}}
            the GitLab webhooks are one group webhook   | GITLAB  | ACTIVE  | {"type":"GITLAB","serverUrl":"https://secret.test","gitlabGroupId":1,"projectHooks":[7]}
            the GitLab webhooks are one group webhook   | GITLAB  | ACTIVE  | {"type":"GITLAB","serverUrl":"https://secret.test","gitlabGroupId":1,"projectHooks":[{"projectId":1}]}
            the GitLab webhooks are one group webhook   | GITLAB  | ACTIVE  | {"type":"GITLAB","serverUrl":"https://secret.test","gitlabGroupId":1,"projectHooks":[{"projectId":1,"hookId":2,"extra":3}]}
            the GitLab webhooks are one group webhook   | GITLAB  | ACTIVE  | {"type":"GITLAB","serverUrl":"https://secret.test","gitlabGroupId":1,"projectHooks":[{"projectId":1,"hookId":2},{"projectId":1,"hookId":3}]}
            the GitLab webhooks are one group webhook   | GITLAB  | ACTIVE  | {"type":"GITLAB","serverUrl":"https://secret.test","gitlabGroupId":1,"gitlabWebhookId":5,"projectHooks":[{"projectId":1,"hookId":2}]}
            the ownership hash of the webhooks          | GITLAB  | ACTIVE  | {"type":"GITLAB","serverUrl":"https://secret.test","gitlabGroupId":1,"webhookOwnershipHash":"00000000000000000000000000000000000000000000000000000000000000000"}
            an Outline subscription has a server        | OUTLINE | PENDING | {"type":"OUTLINE","webhookSubscriptionId":"s"}
            """)
    void shouldStopBeforeTheFirstChangeSetWhenTheNewShapeCannotHoldAConnection(
            String rule, String kind, String state, String config) throws Exception {
        var owner = copyOfBaseline();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, config)
                VALUES (971909, 971909, '%s', 'broken', '%s', '%s')
                """.formatted(kind, state, config));

        assertStopsBeforeTheFirstChangeSet(owner);

        // The migration guide lists the connection with the same statement and other columns at its end.
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        startCheck("broken")
                                .replace(
                                        "SELECT count(*) FROM broken",
                                        "SELECT connection_id || ' ' || rule FROM broken")))
                .singleElement()
                .asString()
                .startsWith("971909 " + rule);
    }

    @Test
    void shouldStopBeforeTheFirstChangeSetWhenTwoConnectionsHoldOneWebhook() throws Exception {
        var owner = copyOfBaseline();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, config)
                VALUES (971901, 971901, 'GITLAB', '1', 'ACTIVE',
                        '{"type":"GITLAB","serverUrl":"https://secret.test","gitlabGroupId":1,"gitlabWebhookId":5}'),
                       (971902, 971902, 'GITLAB', '1', 'UNINSTALLED', '{"type":"GITLAB",
                        "serverUrl":"https://Secret.test/","gitlabGroupId":2,"projectHooks":[{"projectId":3,"hookId":5}]}'),
                       (971903, 971903, 'GITLAB', '1', 'ACTIVE',
                        '{"type":"GITLAB","serverUrl":"https://gitlab.example.test","gitlabGroupId":1,"gitlabWebhookId":5}');
                """);

        assertStopsBeforeTheFirstChangeSet(owner);

        assertThat(PracticeMigrationFixture.column(
                        owner,
                        startCheck("held").replace("SELECT count(*) FROM held", "SELECT connection_id FROM held")
                                + " ORDER BY 1"))
                .containsExactly("971901", "971902");
    }

    private static void assertStopsBeforeTheFirstChangeSet(TestDatabase owner) throws Exception {
        String stored = """
                SELECT to_jsonb(c)::text FROM connection AS c
                UNION ALL SELECT 'change sets ' || count(*) FROM databasechangelog
                UNION ALL SELECT 'columns ' || count(*) FROM information_schema.columns WHERE table_schema = 'public'
                ORDER BY 1
                """;
        var before = PracticeMigrationFixture.column(owner, stored);

        assertThatThrownBy(() -> PostgreSQLTestContainer.migrateDatabase(owner, "prod"))
                .hasStackTraceContaining(
                        "The upgrade stopped before it changed the database, because a stored connection")
                .satisfies(failure ->
                        assertThat(Throwables.getStackTrace(failure)).doesNotContainIgnoringCase("secret.test"));

        assertThat(PracticeMigrationFixture.column(owner, stored)).isEqualTo(before);
    }

    /** The statement of the check at the start of the changelog that counts the rows of {@code rows}. */
    private static String startCheck(String rows) throws Exception {
        var files =
                new PathMatchingResourcePatternResolver().getResources("classpath*:db/changelog/next/*" + CHANGELOG);
        try (var input = files[0].getInputStream()) {
            var checks = DocumentBuilderFactory.newInstance()
                    .newDocumentBuilder()
                    .parse(input)
                    .getElementsByTagName("sqlCheck");
            return IntStream.range(0, checks.getLength())
                    .mapToObj(index -> checks.item(index).getTextContent().strip())
                    .filter(statement -> statement.contains("FROM " + rows))
                    .findFirst()
                    .orElseThrow();
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            A stored connection has no server address | GITHUB | {"type":"GITHUB_PAT"}
            A stored connection has no server address | GITLAB | {"type":"GITLAB","serverUrl":" ","gitlabGroupId":1}
            is not a valid URL: [971909]              | GITLAB | {"type":"GITLAB","serverUrl":"https://secret.test:port","gitlabGroupId":1}
            """)
    void shouldStopAndNameTheConnectionWhenOnlyTheChangeSetCanFindTheProblem(String reason, String kind, String config)
            throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, config)
                VALUES (971909, 971909, '%s', 'broken', 'ACTIVE', '%s')
                """.formatted(kind, config));

        assertThatThrownBy(() -> upgrade(owner))
                .hasStackTraceContaining(reason)
                .hasStackTraceContaining("971909")
                .satisfies(
                        failure -> assertThat(Throwables.getStackTrace(failure)).doesNotContain("secret.test"));

        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT config = '" + config + "' AND version = 0 FROM connection WHERE id = 971909"))
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(owner, "SELECT to_regclass('public.connection_hook')"))
                .containsOnlyNulls();
    }

    @Test
    void shouldStopWhenTwoConnectionsHoldOneWebhookOnTwoSpellingsOfOneServer() throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, config)
                VALUES (971901, 971901, 'GITLAB', '1', 'ACTIVE',
                        '{"type":"GITLAB","serverUrl":"https://gitlab.com","gitlabGroupId":1,"gitlabWebhookId":5}'),
                       (971902, 971902, 'GITLAB', '1', 'ACTIVE', '{"type":"GITLAB",
                        "serverUrl":"https://GitLab.com:443/","gitlabGroupId":2,"projectHooks":[{"projectId":3,"hookId":5}]}'),
                       (971903, 971903, 'GITLAB', '1', 'ACTIVE',
                        '{"type":"GITLAB","serverUrl":"https://gitlab.example.test","gitlabGroupId":1,"gitlabWebhookId":5}');
                """);

        assertThatThrownBy(() -> upgrade(owner)).hasStackTraceContaining("connections 971901, 971902");

        PracticeMigrationFixture.execute(
                owner, "UPDATE connection SET config = config || '{\"projectHooks\":[]}' WHERE id = 971902");
        upgrade(owner);
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT connection_id FROM connection_hook_holders('GROUP', '5') ORDER BY connection_id"))
                .containsExactly("971901", "971903");
    }

    @Test
    void shouldCopyARowThatAnOldServerCommitsWhileTheUpgradeWaits() throws Exception {
        var owner = copy();
        try (var writer = connect(owner);
                var statement = writer.createStatement()) {
            writer.setAutoCommit(false);
            statement.execute("""
                    INSERT INTO connection (id, workspace_id, kind, instance_key, state, state_reason, config)
                    VALUES (971901, 971901, 'GITLAB', '1', 'ACTIVE', 'late', '{"type":"GITLAB",
                        "serverUrl":"https://gitlab.com","gitlabGroupId":1,"gitlabWebhookId":5}')
                    """);
            var upgrade = CompletableFuture.runAsync(() -> upgradeUnchecked(owner));
            awaitWaiter(owner, "connection");
            writer.commit();
            upgrade.join();
        }

        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT connection_id FROM connection_hook_holders('GROUP', '5')"))
                .containsExactly("971901");
    }

    @Test
    void shouldRefuseAnOldServerThatWritesAfterTheUpgradeReadTheConnections() throws Exception {
        var owner = copy();
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, config)
                VALUES (971901, 971901, 'GITLAB', '1', 'ACTIVE',
                        '{"type":"GITLAB","serverUrl":"https://gitlab.com","gitlabGroupId":1,"gitlabWebhookId":5}')
                """);
        try (var blocker = connect(owner);
                var statement = blocker.createStatement()) {
            // The upgrade takes the connections first and drops the old Slack guard later, so it stops between the two.
            blocker.setAutoCommit(false);
            statement.execute("LOCK TABLE slack_binding_guard IN ACCESS SHARE MODE");
            var upgrade = CompletableFuture.runAsync(() -> upgradeUnchecked(owner));
            awaitWaiter(owner, "slack_binding_guard");
            var writer = CompletableFuture.runAsync(() -> PracticeMigrationFixture.execute(owner, """
                    UPDATE connection SET config = '{"type":"GITLAB","serverUrl":"https://gitlab.com","gitlabGroupId":1,
                        "gitlabWebhookId":6}' WHERE id = 971901
                    """));
            awaitWaiter(owner, "connection");
            blocker.commit();
            upgrade.join();
            assertThatThrownBy(writer::join).hasStackTraceContaining("ck_connection_settings");
        }
        // One old key in the new settings, and a whole old row, with and without the column that is gone.
        assertRefused(
                owner,
                "UPDATE connection SET config = config || '{\"serverUrl\":null}' WHERE id = 971901",
                "ck_connection_settings");
        String columns = "INSERT INTO connection (workspace_id, kind, instance_key, state, config";
        String values = " VALUES (971902, 'OUTLINE', 'old', 'UNINSTALLED', '{\"type\":\"OUTLINE\"}'";
        assertRefused(owner, columns + ")" + values + ")", "ck_connection_settings");
        assertRefused(owner, columns + ", state_reason)" + values + ", 'old')", "state_reason");
        assertRefused(
                owner,
                columns + ") VALUES (971902, 'GITHUB', 'new', 'ACTIVE', '{\"mode\":\"GITHUB_PAT\"}')",
                "ck_connection_server_url");

        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws(' ', c.id, c.server_url, c.version, h.native_id) FROM connection c
                JOIN connection_hook_registration r ON r.connection_id = c.id JOIN connection_hook h ON h.registration_id = r.id
                WHERE c.workspace_id IN (971901, 971902)
                """)).containsExactly("971901 https://gitlab.com 1 5");
        assertThatCode(() -> PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (workspace_id, kind, instance_key, state, server_url, origin, config)
                VALUES (971902, 'GITHUB', 'new', 'ACTIVE', 'https://github.com', 'https://github.com',
                        '{"mode":"GITHUB_PAT"}')
                """)).doesNotThrowAnyException();
    }

    @Test
    void shouldLetTheServerAskForWebhooksWithoutAWorkspaceAndReadOnlyThoseOfItsOwn() throws Exception {
        var owner = copy();
        upgrade(owner);
        var app = PostgreSQLTestContainer.asApplication(owner);
        assertThat(PracticeMigrationFixture.column(app, "SELECT public.connection_hook_recorded()"))
                .containsExactly("f");
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, server_url, origin, gitlab_group_id, config)
                VALUES (971901, 971901, 'GITLAB', '1', 'UNINSTALLED', 'https://gitlab.com', 'https://gitlab.com', 1,
                        '{"mode":"GITLAB"}');
                INSERT INTO connection_hook_registration (id, workspace_id, connection_id, target)
                VALUES ('00000000-0000-4000-8000-000000971901', 971901, 971901, 'PROJECT');
                INSERT INTO connection_hook (id, registration_id, workspace_id, target, project_id, native_id)
                VALUES (gen_random_uuid(), '00000000-0000-4000-8000-000000971901', 971901, 'PROJECT', 3, '5');
                """);

        assertThat(PracticeMigrationFixture.column(app, "SELECT public.connection_hook_recorded()"))
                .containsExactly("t");
        assertThat(PracticeMigrationFixture.column(
                        app, "SELECT connection_id FROM public.connection_hook_holders('PROJECT', '5')"))
                .containsExactly("971901");
        assertThat(PracticeMigrationFixture.column(app, "SELECT id FROM connection_hook"))
                .isEmpty();
        assertThat(PracticeMigrationFixture.column(app, "SELECT id FROM connection_hook_registration"))
                .isEmpty();
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            a second registration of a connection | uq_connection_hook_registration_connection | (gen_random_uuid(), 971901, 971901, 'GROUP', NULL)
            a connection of another workspace     | sfk_connection_hook_registration_owner     | (gen_random_uuid(), 971902, 971901, 'GROUP', NULL)
            a route without a subscription        | ck_connection_hook_registration_route      | (gen_random_uuid(), 971902, 971902, 'GROUP', 'route')
            """)
    void shouldRefuseARegistrationWithoutOneOwner(String change, String constraint, String row) throws Exception {
        assertRefused(
                hooks(),
                "INSERT INTO connection_hook_registration (id, workspace_id, connection_id, target, route) VALUES "
                        + row,
                constraint);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            a second webhook of a group          | uq_connection_hook_project      | '00000000-0000-4000-8000-000000971901', 971901, 'GROUP', NULL, '6'
            a project webhook beside a group one | sfk_connection_hook_registration | '00000000-0000-4000-8000-000000971902', 971902, 'PROJECT', 3, '6'
            another workspace                    | sfk_connection_hook_registration | '00000000-0000-4000-8000-000000971902', 971901, 'GROUP', NULL, '6'
            a project webhook without a project  | ck_connection_hook_project      | '00000000-0000-4000-8000-000000971901', 971901, 'PROJECT', NULL, '6'
            an ID that is not a number           | ck_connection_hook_native_id    | '00000000-0000-4000-8000-000000971901', 971901, 'GROUP', NULL, 'six'
            """)
    void shouldRefuseAWebhookThatDoesNotFitItsRegistration(String change, String constraint, String values)
            throws Exception {
        assertRefused(
                hooks(),
                "INSERT INTO connection_hook (id, registration_id, workspace_id, target, project_id, native_id)"
                        + " VALUES (gen_random_uuid(), " + values + ")",
                constraint);
    }

    /** The whole upgrade, so the rules have their final form. They hold beside the rows of the conversion seed. */
    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            a webhook in another workspace       | sfk_connection_webhook_registration | INSERT INTO connection_webhook (id, registration_id, workspace_id, target, native_id) SELECT gen_random_uuid(), id, 971802, 'GROUP', '6' FROM connection_webhook_registration WHERE connection_id = 971801
            a project webhook beside a group one | sfk_connection_webhook_registration | INSERT INTO connection_webhook (id, registration_id, workspace_id, target, project_id, native_id) SELECT gen_random_uuid(), id, 971801, 'PROJECT', 3, '6' FROM connection_webhook_registration WHERE connection_id = 971801
            an active Slack without its team     | ck_connection_provider_ids          | UPDATE connection SET state = 'ACTIVE', provider_team_id = NULL WHERE id = 971804
            """)
    void shouldRefuseTheWrongRowAfterTheWholeUpgradeFromTheBaseline(String change, String constraint, String statement)
            throws Exception {
        var owner = copyOfBaseline();
        PracticeMigrationFixture.execute(owner, seed("connection-columns.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        assertRefused(owner, statement, constraint);
    }

    @Test
    void shouldAdmitANewToolWithAnAddressAndKeepTheExistingAddressRules() throws Exception {
        var owner = copy();
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, server_url, origin, config)
                VALUES (971901, 971901, 'QUILLROOM', 'fixture', 'ACTIVE', 'https://quillroom.example.test',
                        'https://quillroom.example.test', '{"mode":"QUILLROOM"}')
                """);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO sync_job (workspace_id, connection_id, kind, type, trigger_source)
                SELECT workspace_id, id, kind, 'INITIAL', 'LIFECYCLE' FROM connection WHERE id = 971901;
                INSERT INTO provider_resource_operation(id, identity_hash, kind, origin, resource_type, parent_id,
                    resource_id, state, created_at, updated_at, next_attempt_at, version, attempt_epoch, removal_attempts)
                VALUES (gen_random_uuid(), repeat('a',64), 'QUILLROOM', 'https://quillroom.example.test', 'SUBSCRIPTION',
                    '', '42', 'CONFIRMATION_REQUIRED', now(), now(), now(), 0, 0, 1)
                """);
        assertRefused(owner, "UPDATE sync_job SET kind = 'quillroom' WHERE connection_id = 971901", "ck_sync_job_kind");
        assertRefused(
                owner,
                "UPDATE provider_resource_operation SET kind = 'quillroom' WHERE kind = 'QUILLROOM'",
                "ck_provider_resource_operation_kind");
        for (String invalid : List.of("quillroom", "1ROOM", "QUILL-ROOM", "Q".repeat(17))) {
            assertRefused(owner, """
                    UPDATE connection SET kind = '%1$s', config = '{"mode":"%1$s"}' WHERE id = 971901
                    """.formatted(invalid), "ck_connection_kind");
        }
        assertRefused(owner, "UPDATE connection SET server_url = ' ' WHERE id = 971901", "ck_connection_server_url");
        assertRefused(owner, """
                UPDATE connection SET kind = 'FIGMA', config = '{"mode":"FIGMA"}' WHERE id = 971901
                """, "ck_connection_server_url");
        assertRefused(owner, """
                UPDATE connection SET kind = 'SLACK', config = '{"mode":"SLACK"}', provider_team_id = 'T1',
                    origin = 'https://slack.com' WHERE id = 971901
                """, "ck_connection_server_url");
        assertRefused(owner, """
                UPDATE connection SET kind = 'GITHUB', config = '{"mode":"GITHUB_PAT"}', server_url = NULL,
                    origin = NULL WHERE id = 971901
                """, "ck_connection_server_url");
    }

    /** A migrated database in which connection 971901 holds a group webhook. Connection 971902 has an empty registration. */
    private static TestDatabase hooks() throws Exception {
        var owner = copy();
        upgrade(owner);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO connection (id, workspace_id, kind, instance_key, state, server_url, origin, gitlab_group_id, config)
                SELECT id, id, 'GITLAB', '1', 'ACTIVE', 'https://gitlab.com', 'https://gitlab.com', id, '{"mode":"GITLAB"}'
                FROM generate_series(971901, 971902) AS id;
                INSERT INTO connection_hook_registration (id, workspace_id, connection_id, target)
                VALUES ('00000000-0000-4000-8000-000000971901', 971901, 971901, 'GROUP'),
                       ('00000000-0000-4000-8000-000000971902', 971902, 971902, 'GROUP');
                INSERT INTO connection_hook (id, registration_id, workspace_id, target, native_id)
                VALUES (gen_random_uuid(), '00000000-0000-4000-8000-000000971901', 971901, 'GROUP', '5');
                """);
        return owner;
    }

    private static void assertRefused(TestDatabase database, String statement, String reason) {
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, statement))
                .hasStackTraceContaining(reason);
    }

    private static String generation(TestDatabase database) {
        return Objects.requireNonNull(
                PracticeMigrationFixture.column(database, "SELECT binding_generation FROM connection WHERE id = 971901")
                        .getFirst());
    }

    /** Waits until a statement of another session waits for the table. */
    private static void awaitWaiter(TestDatabase database, String table) {
        await().atMost(Duration.ofSeconds(4))
                .pollInterval(Duration.ofMillis(20))
                .until(() -> PracticeMigrationFixture.column(
                                database,
                                "SELECT 1 FROM pg_locks WHERE NOT granted AND relation = to_regclass('public." + table
                                        + "') LIMIT 1")
                        .equals(List.of("1")));
    }

    private static String name() {
        return "connection_columns_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static TestDatabase copy() {
        return PostgreSQLTestContainer.asOwner(TestDatabaseCleanup.copyDatabase(name(), BEFORE));
    }

    /** A copy does not keep the owner of its template, and a change set after the baseline creates a schema. */
    private static TestDatabase copyOfBaseline() {
        String name = name();
        var database = TestDatabaseCleanup.copyDatabase(name, BASELINE);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static void upgrade(TestDatabase database) throws Exception {
        try (var connection = connect(database);
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static void upgradeUnchecked(TestDatabase database) {
        try {
            upgrade(database);
        } catch (Exception exception) {
            throw new IllegalStateException("The upgrade failed", exception);
        }
    }

    private static String seed(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                ConnectionColumnsMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
