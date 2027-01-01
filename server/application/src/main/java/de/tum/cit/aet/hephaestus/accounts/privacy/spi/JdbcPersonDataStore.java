package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Shared key-only mechanics; modules own explicit predicates, export allowlists and erasure policy. */
public class JdbcPersonDataStore implements PersonDataCatalog.Store {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String store;
    private final String table;
    private final String predicate;
    private final List<String> columns;
    private final List<String> keys;
    private final String redaction;

    public JdbcPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            String store,
            String table,
            String predicate,
            String columns,
            String keys,
            String redaction) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.store = store;
        this.table = table;
        this.predicate = predicate;
        this.columns = List.of(columns.split(","));
        this.keys = List.of(keys.split(","));
        this.redaction = redaction;
    }

    @Override
    public String store() {
        return store;
    }

    /** Each part in quotes: a table of a tool has its schema before a point. */
    private String quotedTable() {
        return "\"" + table.replace(".", "\".\"") + "\"";
    }

    private String keyExpression() {
        return "jsonb_build_object("
                + String.join(
                        ",",
                        keys.stream()
                                .map(k -> "'" + k + "',t.\"" + k + "\"::text")
                                .toList()) + ")";
    }

    /**
     * Native identities in this scope with the exact source origin that issued each subject.
     * Join in the store's statement so selection, live export and erasure each see a single database snapshot.
     */
    public static String identitiesWithOrigins() {
        return """
                SELECT i.subject, i."teamId", lower(p.type) AS provider, p.server_url AS origin
                FROM jsonb_to_recordset(CAST(:identities AS jsonb)) AS i("providerId" bigint, subject text, "teamId" text)
                JOIN integration_server p ON p.id = i."providerId"
                """;
    }

    public static Map<String, Object> parameters(PersonScope scope, ObjectMapper mapper) {
        return Map.of(
                "derivedJobs",
                new SqlArrayValue("uuid", scope.derivedJobIds().toArray()),
                "derivedResults",
                new SqlArrayValue("uuid", scope.derivedResultIds().toArray()),
                "users",
                new SqlArrayValue("bigint", scope.userIds().toArray()),
                "conversations",
                new SqlArrayValue("bigint", scope.conversationIds().toArray()),
                "documents",
                new SqlArrayValue("bigint", scope.outlineDocumentIds().toArray()),
                "items",
                new SqlArrayValue("bigint", scope.scmArtifactIds().toArray()),
                "account",
                Objects.requireNonNullElse(scope.accountId(), -1L),
                "identities",
                mapper.writeValueAsString(scope.identities()));
    }

    @Override
    public PersonDataSelection select(PersonScope scope) {
        return selectUsing(parameters(scope, mapper));
    }

    protected PersonDataSelection selectUsing(Map<String, Object> bindings) {
        return selectWhere(bindings, predicate);
    }

    /** The rows of the person for which {@code condition} holds too. */
    protected final PersonDataSelection selectAlso(PersonScope scope, String condition) {
        return selectWhere(parameters(scope, mapper), "(" + predicate + ") AND (" + condition + ")");
    }

    private PersonDataSelection selectWhere(Map<String, Object> bindings, String where) {
        return new PersonDataSelection(jdbc.query(
                "SELECT " + keyExpression() + "::text FROM " + quotedTable() + " t WHERE " + where + " ORDER BY "
                        + keyExpression() + "::text",
                bindings,
                (rs, row) -> {
                    JsonNode key = mapper.readTree(Objects.requireNonNull(rs.getString(1)));
                    Map<String, String> values = new LinkedHashMap<>();
                    for (String column : keys)
                        values.put(column, key.path(column).asString());
                    return new PersonDataSelection.RowKey(values);
                }));
    }

    private Map<String, Object> selectionParameters(PersonDataSelection selection) {
        return Map.of(
                "keys",
                mapper.writeValueAsString(selection.rows().stream()
                        .map(PersonDataSelection.RowKey::columns)
                        .toList()));
    }

    private String selected() {
        return "EXISTS (SELECT 1 FROM jsonb_populate_recordset(NULL::" + quotedTable()
                + ",CAST(:keys AS jsonb)) selected WHERE "
                + String.join(
                        " AND ",
                        keys.stream()
                                .map(key -> "t.\"" + key + "\"=selected.\"" + key + "\"")
                                .toList())
                + ")";
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        return exportWhere(selectionParameters(selection), selected());
    }

    protected List<JsonNode> exportMatchingScope(PersonDataSelection selection, PersonScope frozenScope) {
        return exportMatchingScope(selection, parameters(frozenScope, mapper));
    }

    protected List<JsonNode> exportMatchingScope(PersonDataSelection selection, Map<String, Object> scopeBindings) {
        var bindings = new LinkedHashMap<>(scopeBindings);
        bindings.putAll(selectionParameters(selection));
        return exportWhere(bindings, "(" + selected() + ") AND (" + predicate + ")");
    }

    private List<JsonNode> exportWhere(Map<String, Object> bindings, String where) {
        String projection = "jsonb_build_object("
                + String.join(
                        ",",
                        columns.stream().map(c -> "'" + c + "',t.\"" + c + "\"").toList()) + ")";
        return jdbc.query(
                "SELECT " + projection + "::text FROM " + quotedTable() + " t WHERE " + where + " ORDER BY "
                        + keyExpression() + "::text",
                bindings,
                (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return 0;
        return eraseWhere(selection, frozenScope, selected());
    }

    /** Erases the selected rows that still match the person when the statement runs ({@link StillMatchingErasure}). */
    protected final long eraseSelectedStillMatching(PersonDataSelection selection, PersonScope scope) {
        return eraseSelectedWhere(selection, scope, predicate);
    }

    /** Erases the selected rows for which {@code condition} holds when the statement runs. */
    protected final long eraseSelectedWhere(PersonDataSelection selection, PersonScope scope, String condition) {
        if (selection.rows().isEmpty()) return 0;
        return eraseWhere(selection, scope, "(" + selected() + ") AND (" + condition + ")");
    }

    protected long eraseIncludingCurrentMatches(PersonDataSelection selection, PersonScope frozenScope) {
        return eraseIncludingCurrentMatches(selection, parameters(frozenScope, mapper));
    }

    protected long eraseIncludingCurrentMatches(PersonDataSelection selection, Map<String, Object> scopeBindings) {
        String where = redaction.isEmpty() ? "(" + selected() + ") OR (" + predicate + ")" : predicate;
        return eraseWhere(selection, scopeBindings, where);
    }

    private long eraseWhere(PersonDataSelection selection, PersonScope frozenScope, String where) {
        return eraseWhere(selection, parameters(frozenScope, mapper), where);
    }

    private long eraseWhere(PersonDataSelection selection, Map<String, Object> scopeBindings, String where) {
        var bindings = new LinkedHashMap<>(scopeBindings);
        bindings.putAll(selectionParameters(selection));
        return jdbc.update(eraseStatement(where), bindings);
    }

    protected String eraseStatement(String where) {
        String command = redaction.isEmpty()
                ? "DELETE FROM " + quotedTable() + " t"
                : "UPDATE " + quotedTable() + " t SET " + redaction;
        return command + " WHERE " + where;
    }

    protected List<JsonNode> querySelected(String projection, String from, PersonDataSelection selection) {
        if (selection.rows().isEmpty()) return List.of();
        return jdbc.query(
                "SELECT " + projection + " FROM " + from + " WHERE " + selected(),
                selectionParameters(selection),
                (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
    }
}
