package de.tum.cit.aet.hephaestus.mentoring.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * ADR 0154, decision 5: the upgrade replaces each stored output of a context tool by the note that the server writes, and
 * each summary by a marker.
 */
@Tag("database")
class StoredToolOutputMigrationTest {
    private static final String CHANGELOG = "-refactor-stored-outputs-become-notes.xml";
    private static final String MARKER =
            "[This summary could quote tool outputs that are no longer stored. Read the sources again for current data.]";
    private static final String OUTPUT = "Alex is away until May.";
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Test
    void shouldReplaceEachStoredOutputByTheNoteThatTheServerWrites() throws Exception {
        TestDatabase database = before();
        JdbcTemplate jdbc = jdbc(database);
        Map<UUID, JsonNode> expected = new LinkedHashMap<>();
        for (List<JsonNode> turn : turns()) {
            UUID conversation = conversation(jdbc);
            List<JsonNode> stored = ContextToolNotes.stored(turn);
            assertThat(stored).hasSameSizeAs(turn);
            for (int seq = 0; seq < turn.size(); seq++) {
                UUID id = entry(jdbc, conversation, seq, turn.get(seq), "");
                // The same numbers as the database returns them.
                expected.put(id, MAPPER.readTree(stored.get(seq).toString()));
            }
        }

        upgrade(database);

        Map<UUID, JsonNode> actual = new LinkedHashMap<>();
        expected.keySet().forEach(id -> actual.put(id, payload(jdbc, id)));
        assertThat(actual).isEqualTo(expected);
        assertThat(actual.toString()).doesNotContain(OUTPUT);
    }

    @Test
    void shouldReplaceEachSummaryAndChangeNoOtherRow() throws Exception {
        TestDatabase database = before();
        JdbcTemplate jdbc = jdbc(database);
        UUID conversation = conversation(jdbc);
        ObjectNode covering = ConversationLedgerFixtures.compaction("summary", OUTPUT, "kept")
                .put("fromSeq", 0)
                .put("toSeq", 3);
        // A failed turn stores its summary without its tool results, so no row says that this one quotes an output.
        UUID failedTurn = entry(jdbc, conversation(jdbc), 0, covering, OUTPUT);
        UUID summary = entry(jdbc, conversation, 0, covering, OUTPUT);
        UUID redactedSummary = entry(jdbc, conversation, 1, covering, "");
        UUID redactedResult = entry(jdbc, conversation, 2, result("call-1", "read"), "");
        jdbc.update(
                "UPDATE conversation_entry SET redacted_at = now() WHERE id IN (?, ?)",
                redactedSummary,
                redactedResult);
        entry(jdbc, conversation, 3, result("call-1", "show_feedback"), "");
        entry(jdbc, conversation, 4, ConversationLedgerFixtures.user("question", OUTPUT), OUTPUT);
        entry(jdbc, conversation, 5, ConversationLedgerFixtures.answer("answer", OUTPUT), OUTPUT);
        Map<String, String> rows = rows(jdbc);

        upgrade(database);

        ObjectNode marked = covering.deepCopy().put("summary", MARKER);
        for (UUID id : List.of(summary, failedTurn)) {
            assertThat(payload(jdbc, id)).isEqualTo(MAPPER.readTree(marked.toString()));
            assertThat(jdbc.queryForObject("SELECT text FROM conversation_entry WHERE id = ?", String.class, id))
                    .isEqualTo(MARKER);
            assertThat(jdbc.queryForObject(
                            "SELECT (to_jsonb(e) - 'payload' - 'text')::text FROM conversation_entry e WHERE id = ?",
                            String.class,
                            id))
                    .as("the marked summary keeps its other columns")
                    .isEqualTo(withoutWords(jdbc, Objects.requireNonNull(rows.remove(id.toString()))));
        }
        assertThat(rows(jdbc)).containsAllEntriesOf(rows);
    }

    /** More rows than one batch holds. A run that stopped between two batches leaves both kinds of rows. */
    @Test
    void shouldFinishAStoppedRunAndChangeNothingAfterwards() throws Exception {
        TestDatabase database = before();
        JdbcTemplate jdbc = jdbc(database);
        UUID conversation = conversation(jdbc);
        for (JsonNode entry :
                List.of(result("call-1", "bash"), ConversationLedgerFixtures.compaction("summary", OUTPUT, "kept"))) {
            jdbc.update(
                    """
                    INSERT INTO conversation_entry(id, conversation_id, created_at, kind, payload, seq, surface, text,
                                                   workspace_id, account_id)
                    SELECT gen_random_uuid(), id, now(), ?, ?::jsonb, n + ?, 'APP', '', workspace_id, account_id
                    FROM conversation CROSS JOIN generate_series(1, 2001) n WHERE id = ?
                    """,
                    ConversationPiEntries.kind(entry).name(),
                    entry.toString(),
                    entry.path("type").asString().equals("compaction") ? 10_000 : 0,
                    conversation);
        }
        upgrade(database);
        assertThat(outputs(jdbc)).isZero();
        Map<String, String> converted = rows(jdbc);
        List<String> written = versions(jdbc);

        UUID left = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM conversation_entry WHERE kind = 'TOOL_RESULT' ORDER BY id DESC LIMIT 1", UUID.class));
        jdbc.update(
                "UPDATE conversation_entry SET payload = ?::jsonb WHERE id = ?",
                result("call-1", "bash")
                        .put("id", payload(jdbc, left).path("id").asString())
                        .toString(),
                left);
        repeat(database, jdbc);

        assertThat(rows(jdbc)).isEqualTo(converted);
        assertThat(versions(jdbc))
                .as("only the row that was left is written")
                .hasSize(4002)
                .satisfies(versions -> {
                    var changed = new ArrayList<>(versions);
                    changed.removeAll(written);
                    assertThat(changed).hasSize(1);
                });
    }

    /**
     * The conversion seed runs on each release that an upgrade can start from: the starting schema (v1.0.0-rc.31), a later
     * release before this change set, and a release that already has it. The owner of the tables runs the change sets,
     * and it may not create temporary objects.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldGiveTheSeededRowsTheirExpectedDisposition(String release) throws Exception {
        String name = "stored_tool_outputs_seed_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        switch (release) {
            case "baseline" -> {
                try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                        var liquibase = new Liquibase(
                                "db/master.xml",
                                new ClassLoaderResourceAccessor(),
                                DatabaseFactory.getInstance()
                                        .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        jdbc(owner).execute(file("stored-tool-outputs.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        jdbc(owner).execute(file("stored-tool-outputs.expect.sql"));
    }

    /** The entries of one turn each: every tool, and every form of a call, an argument, a time and a message. */
    private static List<List<JsonNode>> turns() {
        List<List<JsonNode>> turns = new ArrayList<>();
        for (String tool : ConversationPiEntries.COPYING_TOOLS) {
            String argument = tool.equals("bash") ? "command" : "path";
            turns.add(List.of(call("call-1", tool, argument, "src/App.java"), result("call-1", tool)));
            turns.add(List.of(result("call-1", tool)));
            for (String value : List.of(
                    "",
                    " \t\u2003\u001f ",
                    "\u2028 \u3000rg -n 'a  b' \u000b\r\n",
                    "\u00a0kept\u00a0",
                    "x".repeat(200),
                    " " + "x".repeat(201),
                    "\ud83d\udd25".repeat(201))) {
                turns.add(List.of(call("call-1", tool, argument, value), result("call-1", tool)));
            }
            turns.add(List.of(
                    ConversationLedgerFixtures.toolCall(
                            "call", "call-1", tool, NODES.objectNode().put(argument, 7)),
                    result("call-1", tool)));
        }
        // The same call id twice in one answer, in two answers, and in an answer before the nearest one.
        ObjectNode twice = call("call-1", "read", "path", "first");
        ((ArrayNode) twice.path("message").path("content"))
                .add(call("call-1", "read", "path", "second")
                        .path("message")
                        .path("content")
                        .path(0));
        turns.add(List.of(twice, result("call-1", "read")));
        turns.add(List.of(
                call("call-1", "read", "path", "first"),
                result("call-1", "read"),
                call("call-1", "read", "path", "second"),
                result("call-1", "read")));
        turns.add(List.of(
                call("call-1", "read", "path", "first"),
                ConversationLedgerFixtures.answer("answer", "Let me look."),
                result("call-1", "read")));
        turns.add(List.of(
                ConversationLedgerFixtures.message("answer", "assistant", NODES.stringNode("words")),
                result("call-1", "read")));

        for (String timestamp : List.of("1791000000123", "1791000000999.9", "0", "\"1791000000123\"", "null")) {
            ObjectNode result = result("call-1", "read");
            message(result).set("timestamp", MAPPER.readTree(timestamp));
            turns.add(List.of(result));
        }
        for (String timestamp : List.of("2026-10-08T07:00:00.123Z", "2026-13-08T07:00:00Z", "yesterday", "")) {
            turns.add(List.of(result("call-1", "read").put("timestamp", timestamp)));
        }
        ObjectNode untimed = result("call-1", "bash");
        untimed.remove("timestamp");
        turns.add(List.of(untimed));

        ObjectNode full = result("call-1", "read").put("unknown", "kept as the server keeps it");
        message(full)
                .put("isError", true)
                .put("durationMs", 42.5)
                .put("usage", OUTPUT)
                .set("details", NODES.objectNode().put("truncation", OUTPUT));
        turns.add(List.of(full));
        ObjectNode bare = result("call-1", "bash");
        message(bare).remove(List.of("isError", "toolCallId"));
        message(bare).put("durationMs", "long");
        turns.add(List.of(bare));
        return turns;
    }

    private static ObjectNode call(String callId, String tool, String argument, String value) {
        return ConversationLedgerFixtures.toolCall(
                "call", callId, tool, NODES.objectNode().put(argument, value));
    }

    private static ObjectNode result(String callId, String tool) {
        return ConversationLedgerFixtures.toolResult("result", callId, tool, OUTPUT, false);
    }

    private static ObjectNode message(ObjectNode entry) {
        return (ObjectNode) entry.path("message");
    }

    private static TestDatabase before() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "stored_tool_outputs_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        jdbc(database).execute("""
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                VALUES (1, 'outputs', 'Outputs', 'outputs', 'ORG', 'ACTIVE');
                """);
        return database;
    }

    /** A conversation of a new person, because a person has one main conversation in a workspace. */
    private static UUID conversation(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                WITH person AS (
                    INSERT INTO account (id, display_name)
                    SELECT coalesce(max(id), 0) + 1, 'Developer' FROM account RETURNING id)
                INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id)
                SELECT ?, now(), now(), id, 1 FROM person
                """, id);
        return id;
    }

    private static UUID entry(JdbcTemplate jdbc, UUID conversation, long seq, JsonNode payload, String text) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO conversation_entry(id, conversation_id, created_at, kind, payload, seq, surface, text,
                                               workspace_id, account_id)
                SELECT ?, id, now(), ?, ?::jsonb, ?, 'APP', ?, workspace_id, account_id FROM conversation WHERE id = ?
                """, id, ConversationPiEntries.kind(payload).name(), payload.toString(), seq, text, conversation);
        return id;
    }

    private static JsonNode payload(JdbcTemplate jdbc, UUID id) {
        return MAPPER.readTree(Objects.requireNonNull(
                jdbc.queryForObject("SELECT payload::text FROM conversation_entry WHERE id = ?", String.class, id)));
    }

    /** Every complete row, by its id. */
    private static Map<String, String> rows(JdbcTemplate jdbc) {
        Map<String, String> rows = new LinkedHashMap<>();
        jdbc.query("SELECT id::text, to_jsonb(e)::text FROM conversation_entry e ORDER BY id", row -> {
            rows.put(row.getString(1), row.getString(2));
        });
        return rows;
    }

    /** The physical version of every row, which each update changes. */
    private static List<String> versions(JdbcTemplate jdbc) {
        return jdbc.query(
                "SELECT id || ' ' || xmin FROM conversation_entry ORDER BY id",
                (row, index) -> Objects.requireNonNull(row.getString(1)));
    }

    private static String withoutWords(JdbcTemplate jdbc, String row) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT (?::jsonb - 'payload' - 'text')::text", String.class, row));
    }

    private static long outputs(JdbcTemplate jdbc) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM conversation_entry WHERE payload::text LIKE ?", Long.class, "%" + OUTPUT + "%"));
    }

    private static void upgrade(TestDatabase database) throws Exception {
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "prod");
    }

    /** Runs the change sets again, as after a run that stopped before Liquibase recorded them. */
    private static void repeat(TestDatabase database, JdbcTemplate jdbc) throws Exception {
        assertThat(jdbc.update("DELETE FROM databasechangelog WHERE filename LIKE ?", "%" + CHANGELOG))
                .isEqualTo(2);
        upgrade(database);
    }

    private static JdbcTemplate jdbc(TestDatabase database) {
        return new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    private static String file(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                StoredToolOutputMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
