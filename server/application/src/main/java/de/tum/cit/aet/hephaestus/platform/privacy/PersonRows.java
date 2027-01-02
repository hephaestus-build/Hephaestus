package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The rows of a person that two database functions read and erase. */
public class PersonRows implements PersonDataCatalog.Store {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    /** Database identifiers cannot be bound as query parameters. */
    public record Functions(String select, String erase) {
        public Functions {
            if (!select.matches("[a-z][a-z0-9_]*") || !erase.matches("[a-z][a-z0-9_]*")) {
                throw new IllegalArgumentException("Expected unqualified database function names");
            }
        }
    }

    private final Functions functions;
    private final String table;
    private final List<String> keys;
    private final List<String> exported;

    public PersonRows(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            Functions functions,
            String table,
            String keys,
            String exported) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.functions = functions;
        this.table = table;
        this.keys = List.of(keys.split(","));
        this.exported = List.of(exported.split(","));
    }

    @Override
    public String store() {
        return table;
    }

    @Override
    public boolean selectionMustStayUnchanged() {
        return false;
    }

    @Override
    public PersonDataSelection select(PersonScope scope) {
        return new PersonDataSelection(
                rows(functions.select(), scope).stream().map(this::key).toList());
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return List.of();
        var selected = new HashSet<>();
        selection.rows().forEach(row -> selected.add(identity(row)));
        return rows(functions.select(), frozenScope).stream()
                .filter(row -> selected.contains(identity(key(row))))
                .<JsonNode>map(this::shown)
                .toList();
    }

    /** Takes the person out of every row, also out of one that came after the admission. */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return eraseRows(frozenScope).size();
    }

    protected final List<JsonNode> eraseRows(PersonScope scope) {
        return rows(functions.erase(), scope);
    }

    private List<JsonNode> rows(String function, PersonScope scope) {
        // Without an account no plan names the person.
        if (scope.accountId() == null) return List.of();
        return jdbc.query(
                "SELECT r::text FROM public." + function + "(:table) r ORDER BY r::text",
                Map.of("table", table),
                (row, _) -> mapper.readTree(Objects.requireNonNull(row.getString(1))));
    }

    protected PersonDataSelection.RowKey key(JsonNode row) {
        var values = new LinkedHashMap<String, String>();
        keys.forEach(key -> values.put(key, row.required(key).asString()));
        return new PersonDataSelection.RowKey(values);
    }

    /** The columns of a selected row that never change. */
    protected Map<String, String> identity(PersonDataSelection.RowKey row) {
        return row.columns();
    }

    protected ObjectNode shown(JsonNode row) {
        ObjectNode shown = mapper.createObjectNode();
        exported.forEach(column -> shown.set(column, row.required(column)));
        return shown;
    }
}
