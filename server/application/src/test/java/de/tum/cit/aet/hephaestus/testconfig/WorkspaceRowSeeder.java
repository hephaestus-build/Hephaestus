package de.tum.cit.aet.hephaestus.testconfig;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Gives a workspace a row in each table that has a {@code workspace_id}, so a test can show that a purge reaches every
 * one of them. A table that already has a row of the workspace keeps it. A required foreign key names a row that
 * exists, of the same workspace where the parent has one, so a cascade works as in production.
 * The triggers of the tables stay quiet.
 */
public final class WorkspaceRowSeeder {
    private static final Pattern FIRST_CHOICE = Pattern.compile("'((?:[^']|'')*)'");

    private static final Timestamp HOUR = Timestamp.from(Instant.parse("2026-01-01T00:00:00Z"));
    private static final Timestamp NEXT_HOUR = Timestamp.from(Instant.parse("2026-01-01T01:00:00Z"));
    private static final UUID EVENT = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
    private static final String CASE_PARTS = """
            {"kind":"seed","identities":[],"repositories":[],"roles":[],"writers":[]}
            """;

    /** The columns that a check limits in a way that neither a default nor a closed list meets. */
    private static final Map<String, Map<String, ?>> VALUES = Map.ofEntries(
            Map.entry(
                    "agent_action",
                    Map.of(
                            "kind",
                            "EMAIL",
                            "payload",
                            "{}",
                            "state",
                            "ADMITTED",
                            "seen",
                            "NOTHING",
                            "wanted",
                            "PRESENT")),
            Map.entry(
                    "artifact",
                    Map.of(
                            "state",
                            "ready",
                            "object_key",
                            new byte[65],
                            "metadata",
                            "{\"pin\":{\"ciphertext\":\"seed\"}}")),
            Map.entry("artifact_dependency", Map.of("source_key", "seed")),
            Map.entry(
                    "captured_version",
                    Map.of("content_sha256", "0".repeat(64), "captured_at", HOUR, "expires_at", NEXT_HOUR)),
            Map.entry("captured_work", Map.of("kind", "web.page")),
            Map.entry(
                    "connection",
                    Map.of(
                            "kind",
                            "GITHUB",
                            "server_url",
                            "https://seed.example",
                            "origin",
                            "https://seed.example",
                            "config",
                            "{\"mode\":\"GITHUB_PAT\"}")),
            Map.entry("connection_webhook", Map.of("native_id", "1")),
            Map.entry("emergency_access", Map.of("reason", "Seed", "started_at", HOUR, "expires_at", NEXT_HOUR)),
            Map.entry("evaluation_case", Map.of("dependencies", CASE_PARTS)),
            Map.entry("evidence", Map.of("use", "CLAIM")),
            Map.entry("feedback_delivery", Map.of("person", "tool:1")),
            Map.entry("finding", Map.of("position", 0, "severity", "MINOR")),
            Map.entry(
                    "github.connected_repository",
                    Map.of(
                            "visibility_class",
                            "UNPROVEN",
                            "proof_state",
                            "PENDING",
                            "proof_reason",
                            "AWAITING_READERS")),
            Map.entry("github.team", Map.of("organization_missing_since", HOUR)),
            Map.entry(
                    "gitlab.connected_project",
                    Map.of(
                            "visibility_class",
                            "UNPROVEN",
                            "proof_state",
                            "PENDING",
                            "proof_reason",
                            "AWAITING_READERS")),
            Map.entry("integration_server", Map.of("type", "GITLAB", "server_url", "https://seed.example")),
            Map.entry("item", Map.of("kind", "gitlab.work_item", "source_tool", "gitlab", "native_id", "1")),
            Map.entry("item_event", Map.of("name", "opened", "item_version", "1")),
            Map.entry("item_event_change", Map.of("field", "title")),
            Map.entry("item_relation", Map.of("origin", "TEXT", "to_link", "0".repeat(64))),
            Map.entry("learning_entry", Map.of("type", "PRACTICE")),
            Map.entry("learning_entry_picture", Map.of("file_name", "seed.svg")),
            Map.entry("learning_entry_version", Map.of("type", "PRACTICE", "source", "PAGE")),
            Map.entry("learning_link", Map.of("from_type", "GUIDE", "from_id", 1L, "to_type", "PRACTICE")),
            Map.entry("llm_budget", Map.of("purse", "WORKSPACE")),
            Map.entry("llm_call_permit", Map.of("band", "BATCH")),
            Map.entry("llm_connection", Map.of("api_protocol", "openai-completions")),
            Map.entry(
                    "llm_usage_event",
                    Map.of("call_state", "SETTLED", "source_id", EVENT, "pricing_state", "UNPRICED")),
            Map.entry("membership", Map.of("role", "MEMBER")),
            Map.entry("outline.document", Map.of("deleted_at", HOUR)),
            Map.entry("plan_goal", Map.of("words", "Goal")),
            Map.entry("provider_resource_operation", Map.of("kind", "GITLAB")),
            Map.entry("repository_connection", Map.of("chosen", true)),
            Map.entry("review", Map.of("audience", "OPERATIONAL", "version_kind", "ITEM_REVISION")),
            Map.entry("review_assignment", Map.of("dependencies", "[]")),
            Map.entry("review_batch", Map.of("kind", "gitlab.merge_request", "from_at", HOUR, "to_at", NEXT_HOUR)),
            Map.entry("review_check", Map.of("revision", "1", "practice_version_id", 1L)),
            Map.entry(
                    "review_occasion",
                    Map.of("id", EVENT, "event_id", EVENT, "name", "opened", "recorded_at", HOUR, "state", "RECORDED")),
            Map.entry("review_schedule", Map.of("kind", "gitlab.merge_request")),
            Map.entry("reviews.answer_option", Map.of("key", "yes")),
            Map.entry("reviews.criterion_basis", Map.of("learning_entry_type", "PRACTICE")),
            Map.entry("reviews.finding_basis", Map.of("learning_entry_type", "PRACTICE")),
            Map.entry("reviews.dispute", Map.of("about", "CLAIM")),
            Map.entry("reviews.evaluator_output", Map.of("status", "REFUSED", "evaluator", "PERSON")),
            Map.entry("reviews.review_check", Map.of("status", "INCONCLUSIVE", "inconclusive_reason", "REFUSED")),
            Map.entry("reviews.workflow_event_off", Map.of("event", "opened")),
            Map.entry("session", Map.of("address", "shared:1")),
            Map.entry(
                    "slack.channel",
                    Map.of(
                            "visibility_class",
                            "UNPROVEN",
                            "proof_state",
                            "PENDING",
                            "proof_reason",
                            "AWAITING_READERS")),
            Map.entry("slack.channel_member", Map.of("slack_user_id", "U1")),
            Map.entry("slack.team_member", Map.of("slack_user_id", "U1")),
            Map.entry("sync_job", Map.of("kind", "GITHUB")),
            Map.entry(
                    "workflow_version",
                    Map.of("workflow_key", "seed", "digest", "0".repeat(64), "files", "{\"criteria.json\":\"{}\"}")),
            Map.entry("workspace_llm_connection", Map.of("api_protocol", "openai-completions")),
            Map.entry("workspace_llm_model", Map.of("pricing_mode", "NO_CHARGE", "price_note", "Seed")));

    /** A tool erases only what its own connection brought. */
    private static final Map<String, String> TOOLS =
            Map.of("figma.", "FIGMA", "slack.", "SLACK", "personal_message_", "SLACK");

    private static final Map<String, ?> FIGMA = Map.of(
            "origin",
            "https://www.figma.com",
            "config",
            "{\"mode\":\"FIGMA\",\"folders\":false}",
            "provider_team_id",
            "seed");

    /** The optional keys that a check requires. */
    private static final Set<String> LINKS = Set.of(
            "board_feedback_source.finding_version_id",
            "connection.server_id",
            "emergency_access.instance_admin_id",
            "feedback_response.finding_version_id",
            "integration_app.organization_id",
            "integration_app.server_id",
            "item.server_id",
            "review_occasion.event_id",
            "reviews.check_person.account_id",
            "reviews.criterion_basis.learning_entry_id",
            "reviews.criterion_basis.learning_entry_version_id",
            "reviews.dispute.finding_version_id",
            "reviews.evidence.finding_version_id",
            "reviews.evidence_person.account_id",
            "reviews.finding_basis.learning_entry_id",
            "reviews.finding_basis.learning_entry_version_id",
            "slack.channel.connection_id",
            "workspace_model_assignment.workspace_model_id");

    private final JdbcTemplate jdbc;
    private final SchemaRowSeeder rows;
    private final long workspace;
    private final Set<String> open = new LinkedHashSet<>();

    private WorkspaceRowSeeder(JdbcTemplate jdbc, long workspace) {
        this.jdbc = jdbc;
        this.rows = new SchemaRowSeeder(jdbc);
        this.workspace = workspace;
    }

    /** @param url of the database, for the administrator that a fixture needs to switch the triggers off */
    public static void seed(String url, long workspace) throws SQLException {
        var administrator = PostgreSQLTestContainer.administrator();
        try (var connection = DriverManager.getConnection(url, administrator.username(), administrator.password())) {
            connection.setAutoCommit(false);
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.queryForObject(
                    "SELECT set_config('hephaestus.organization_id', organization_id::text, true) FROM workspace WHERE id = ?",
                    String.class,
                    workspace);
            new WorkspaceRowSeeder(jdbc, workspace).seedAll();
            connection.commit();
        }
    }

    private void seedAll() {
        var failed = new ArrayList<String>();
        for (String table : DatabaseTestUtils.workspaceTables(jdbc)) {
            jdbc.execute("SAVEPOINT seed");
            try {
                seed(table, Map.of());
            } catch (RuntimeException failure) {
                jdbc.execute("ROLLBACK TO SAVEPOINT seed");
                open.clear();
                failed.add(table + ": "
                        + Objects.requireNonNullElse(failure.getMessage(), "")
                                .lines()
                                .filter(line -> line.contains("ERROR") || line.contains("seed"))
                                .findFirst()
                                .orElse(failure.toString()));
            }
        }
        if (!failed.isEmpty()) throw new IllegalStateException("No row for\n" + String.join("\n", failed));
    }

    /** @param wanted for each column that must have a value, that value, or nothing where any will do */
    private Map<String, @Nullable Object> seed(String table, Map<String, Optional<Object>> wanted) {
        boolean scoped = DatabaseTestUtils.workspaceTables(jdbc).contains(table);
        var given = wanted.values().stream().flatMap(Optional::stream).toArray();
        String find = "SELECT * FROM " + table + (scoped ? " WHERE workspace_id = " + workspace : " WHERE true")
                + wanted.entrySet().stream()
                        .map(column ->
                                " AND " + column.getKey() + (column.getValue().isPresent() ? " = ?" : " IS NOT NULL"))
                        .collect(Collectors.joining())
                + " LIMIT 1";
        var found = jdbc.queryForList(find, given);
        if (!found.isEmpty()) return found.getFirst();
        if (!open.add(table)) throw new IllegalStateException("seed: a cycle of required keys: " + open);
        var row = new LinkedHashMap<String, Object>();
        if (scoped) row.put("workspace_id", workspace);
        row.putAll(choices(table));
        Map<String, ?> fixed =
                wanted.containsValue(Optional.of((Object) "FIGMA")) ? FIGMA : VALUES.getOrDefault(table, Map.of());
        row.putAll(fixed);
        for (var key : requiredKeys(table, row.keySet())) {
            var parentValues = new LinkedHashMap<String, Optional<Object>>();
            for (int i = 0; i < key.columns().size(); i++)
                parentValues.put(
                        key.parentColumns().get(i),
                        Optional.ofNullable(fixed.get(key.columns().get(i))));
            if (key.parent().equals("connection"))
                TOOLS.entrySet().stream()
                        .filter(tool -> table.startsWith(tool.getKey()))
                        .forEach(tool -> parentValues.put("kind", Optional.of(tool.getValue())));
            var parent = key.parent().equals("workspace")
                    ? jdbc.queryForMap("SELECT * FROM workspace WHERE id = ?", workspace)
                    : seed(key.parent(), parentValues);
            for (int i = 0; i < key.columns().size(); i++)
                row.put(
                        key.columns().get(i),
                        Objects.requireNonNull(parent.get(key.parentColumns().get(i))));
        }
        wanted.forEach((column, value) -> value.ifPresent(it -> row.put(column, it)));
        rows.insert(table, row);
        open.remove(table);
        return jdbc.queryForList(find, given).getFirst();
    }

    private record Key(String parent, List<String> columns, List<String> parentColumns) {}

    /** The keys with a required column, and those that a caller's value names. */
    private List<Key> requiredKeys(String table, Set<String> given) {
        return jdbc
                .query(
                        """
                SELECT""" + OwnSchemas.name("p") + """
                , ARRAY(SELECT a.attname::text FROM unnest(k.conkey) WITH ORDINALITY u(n, i)
                        JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = u.n ORDER BY u.i),
                  ARRAY(SELECT a.attname::text FROM unnest(k.confkey) WITH ORDINALITY u(n, i)
                        JOIN pg_attribute a ON a.attrelid = k.confrelid AND a.attnum = u.n ORDER BY u.i)
                FROM pg_constraint k JOIN pg_class p ON p.oid = k.confrelid
                WHERE k.contype = 'f' AND k.conrelid = ?::regclass AND k.conparentid = 0
                  AND NOT EXISTS (SELECT FROM pg_attribute a WHERE a.attrelid = k.conrelid AND a.attnum = ANY (k.conkey)
                                  AND NOT a.attnotnull
                                  AND NOT ?::text || '.' || a.attname = ANY (?))
                ORDER BY cardinality(k.conkey), k.conname
                """,
                        (rs, n) -> new Key(
                                rs.getString(1),
                                List.of((String[]) rs.getArray(2).getArray()),
                                List.of((String[]) rs.getArray(3).getArray())),
                        table,
                        table,
                        LINKS.toArray(String[]::new))
                .stream()
                .filter(key ->
                        !given.containsAll(key.columns()) || key.columns().contains("organization_id"))
                .toList();
    }

    /** The first value of each closed list of a required column. */
    private Map<String, Object> choices(String table) {
        var first = new HashMap<String, Object>();
        jdbc.query(
                """
                SELECT a.attname, pg_get_constraintdef(k.oid) FROM pg_constraint k
                JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = k.conkey[1]
                WHERE k.contype = 'c' AND k.conrelid = ?::regclass AND cardinality(k.conkey) = 1 AND a.attnotnull
                  AND pg_get_constraintdef(k.oid) ~ '= ANY'
                """,
                rs -> {
                    var choice = FIRST_CHOICE.matcher(rs.getString(2));
                    if (choice.find()) first.put(rs.getString(1), choice.group(1));
                },
                table);
        return first;
    }
}
