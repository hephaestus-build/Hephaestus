package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * The tables of Slack and Outline move to the schemas {@code slack} and {@code outline}, with their rows, their rights
 * and their sequences. Nothing stays in {@code public} under an old name.
 */
@Tag("database")
class SlackOutlineSchemasMigrationTest {
    private static final String CHANGELOG = "20261231235903-refactor-slack-and-outline-schemas.xml";
    private static final long WORKSPACE = 983_100;

    /** The name of each table in {@code public} before the move, and its name after it. */
    private static final Map<String, String> MOVED = moved();

    /** The choice of a person and the member of a channel have no number of their own: their key names the person. */
    private static final List<String> NUMBERED = MOVED.keySet().stream()
            .filter(table ->
                    !Set.of("slack_participant_consent", "slack_channel_member").contains(table))
            .toList();

    @Test
    void shouldKeepTheRowsOfEachTableUnderItsNewName() throws Exception {
        var database = upgraded();

        MOVED.forEach((before, after) -> {
            assertThat(column(database, "SELECT count(*) FROM " + after))
                    .as(after)
                    .containsExactly("1");
            assertThat(column(database, "SELECT to_regclass('public." + before + "')::text"))
                    .as(before)
                    .containsOnlyNulls();
        });
        assertThat(column(database, "SELECT slack_thread_ts FROM slack.thread")).containsExactly("1700000000.000001");
        assertThat(column(database, """
                SELECT conname FROM pg_constraint
                WHERE conrelid = 'slack.thread'::regclass AND contype IN ('p', 'u', 'f') ORDER BY conname
                """))
                .as("a constraint keeps its name")
                .containsExactly(
                        "sfk_slack_thread_monitor",
                        "sfk_slack_thread_workspace",
                        "slack_thread_pkey",
                        "uk_slack_thread",
                        "uk_slack_thread_tenant");
        assertThat(column(
                        database,
                        "SELECT schemaname FROM pg_indexes WHERE indexname = 'idx_slack_thread_participants'"))
                .as("an index moves with its table")
                .containsExactly("slack");
    }

    @Test
    void shouldGiveANewRowTheNextNumberOfTheMovedSequence() throws Exception {
        var database = upgraded();

        for (String before : NUMBERED) {
            String after = MOVED.get(before);
            assertThat(column(database, "SELECT pg_get_serial_sequence('" + after + "', 'id')"))
                    .as(after)
                    .containsExactly(after + "_id_seq");
            assertThat(column(database, "SELECT to_regclass('public." + before + "_id_seq')::text"))
                    .as(before)
                    .containsOnlyNulls();
        }
        asServer(database, jdbc -> jdbc.update("""
                INSERT INTO slack.thread(workspace_id, slack_channel_id, slack_thread_ts)
                VALUES (?, 'C1', '1700000001.000001')
                """, WORKSPACE));
        assertThat(column(database, "SELECT id FROM slack.thread ORDER BY id")).containsExactly("1", "2");
    }

    @Test
    void shouldLetTheServerRoleReadAndWriteEachTableAndCreateNone() throws Exception {
        var database = upgraded();

        for (String schema : List.of("slack", "outline"))
            assertThat(column(database, """
                    SELECT has_schema_privilege('hephaestus_app', '%1$s', 'USAGE')::text || ' '
                        || has_schema_privilege('hephaestus_app', '%1$s', 'CREATE')::text
                    """.formatted(schema))).as(schema).containsExactly("true false");
        // has_table_privilege with a list is true for any one of its rights, so each right has its own row.
        for (String after : MOVED.values())
            assertThat(column(database, """
                    SELECT right_name FROM unnest(ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE']) AS right_name
                    WHERE has_table_privilege('hephaestus_app', '%s', right_name) ORDER BY right_name
                    """.formatted(after)))
                    .as(after)
                    .containsExactly("DELETE", "INSERT", "SELECT", "UPDATE");
        String own = "slack_thread_ts = '1700000002.000001'";
        asServer(database, jdbc -> {
            assertThat(jdbc.update("""
                    INSERT INTO slack.thread(workspace_id, slack_channel_id, slack_thread_ts)
                    VALUES (?, 'C1', '1700000002.000001')
                    """, WORKSPACE)).isOne();
            assertThat(jdbc.update("UPDATE slack.thread SET message_count = 2 WHERE " + own))
                    .isOne();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM slack.thread", Long.class))
                    .isEqualTo(2);
            assertThat(jdbc.update("DELETE FROM slack.thread WHERE " + own)).isOne();
        });
    }

    @Test
    void shouldGiveEachTableItsOldNameBackOnRollback() throws Exception {
        var database = upgraded();

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }

        MOVED.forEach((before, after) -> assertThat(column(database, "SELECT count(*) FROM public." + before))
                .as(before)
                .containsExactly("1"));
        assertThat(column(database, "SELECT pg_get_serial_sequence('public.slack_thread', 'id')"))
                .containsExactly("public.slack_thread_id_seq");
        assertThat(column(database, "SELECT nspname FROM pg_namespace WHERE nspname IN ('slack', 'outline')"))
                .isEmpty();
    }

    /** A database with one row in each table before the change set, and then the change set. */
    private static TestDatabase upgraded() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "tool_schemas_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        live(database, jdbc -> {
            jdbc.update("""
                    INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                    VALUES (?, 'tool-schemas', 'Tool schemas', 'tool-schemas', 'ORG', 'ACTIVE')
                    """, WORKSPACE);
            // The rows name a connection and an account that this test does not store.
            jdbc.execute("SET session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(jdbc);
            Map<String, Object> channel =
                    Map.of("workspace_id", WORKSPACE, "slack_team_id", "T1", "slack_channel_id", "C1");
            rows.insert("slack_monitored_channel", with(channel, Map.of("channel_name", "team")));
            rows.insert(
                    "slack_thread",
                    Map.of(
                            "workspace_id",
                            WORKSPACE,
                            "slack_channel_id",
                            "C1",
                            "slack_thread_ts",
                            "1700000000.000001"));
            rows.insert(
                    "slack_message",
                    with(
                            channel,
                            Map.of("slack_ts", "1700000000.000001", "author_slack_user_id", "U1", "text", "Words")));
            rows.insert(
                    "slack_channel_consent_event",
                    Map.of(
                            "workspace_id",
                            WORKSPACE,
                            "slack_channel_id",
                            "C1",
                            "to_state",
                            "ACTIVE",
                            "reason",
                            "Agreed"));
            rows.insert(
                    "slack_participant_consent",
                    Map.of("workspace_id", WORKSPACE, "slack_team_id", "T1", "slack_user_id", "U1"));
            rows.insert("slack_channel_member", with(channel, Map.of("connection_id", 1L, "slack_user_id", "U1")));
            rows.insert(
                    "slack_personal_context_grant",
                    Map.of(
                            "workspace_id",
                            WORKSPACE,
                            "account_id",
                            1L,
                            "connection_id",
                            1L,
                            "team_id",
                            "T1",
                            "slack_user_id",
                            "U1",
                            "generation",
                            1,
                            "terms_version",
                            1,
                            "granted_at",
                            Timestamp.from(Instant.parse("2026-11-01T10:00:00Z"))));
            String collection = UUID.randomUUID().toString();
            Map<String, Object> outline =
                    Map.of("workspace_id", WORKSPACE, "connection_id", 1L, "collection_id", collection);
            rows.insert("outline_collection", with(outline, Map.of("state", "ENABLED", "sync_status", "COMPLETE")));
            rows.insert(
                    "outline_document",
                    with(outline, Map.of("document_id", UUID.randomUUID().toString())));
        });
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        return database;
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static void live(TestDatabase database, Consumer<JdbcTemplate> writes) throws SQLException {
        try (var connection =
                DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
            writes.accept(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
        }
    }

    /** One transaction of the server's role, bound to the workspace of the rows. */
    private static void asServer(TestDatabase database, Consumer<JdbcTemplate> writes) throws SQLException {
        live(database, jdbc -> {
            jdbc.execute("BEGIN");
            jdbc.execute("SET LOCAL ROLE hephaestus_app");
            jdbc.execute("SET LOCAL hephaestus.owner_workspace = '" + WORKSPACE + "'");
            writes.accept(jdbc);
            jdbc.execute("COMMIT");
        });
    }

    private static List<@Nullable String> column(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql);
    }

    private static Map<String, Object> with(Map<String, Object> shared, Map<String, Object> own) {
        var row = new LinkedHashMap<>(shared);
        row.putAll(own);
        return row;
    }

    private static Map<String, String> moved() {
        var moved = new LinkedHashMap<String, String>();
        moved.put("slack_monitored_channel", "slack.channel");
        moved.put("slack_thread", "slack.thread");
        moved.put("slack_message", "slack.message");
        moved.put("slack_channel_consent_event", "slack.channel_consent_event");
        moved.put("slack_participant_consent", "slack.participant_consent");
        moved.put("slack_channel_member", "slack.channel_member");
        moved.put("slack_personal_context_grant", "slack.personal_context_grant");
        moved.put("outline_collection", "outline.collection");
        moved.put("outline_document", "outline.document");
        return moved;
    }
}
