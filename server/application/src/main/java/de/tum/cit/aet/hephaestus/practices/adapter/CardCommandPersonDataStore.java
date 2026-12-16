package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A request spans workspaces. It keeps its account binding throughout selection, export and erasure. */
record CardCommandPersonDataStore(
        NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, PersonIdentityResolver identities, String feedbackIds)
        implements PersonDataContributor {

    @Override
    public String store() {
        return "card_command";
    }

    @Override
    public PersonDataSelection select(PersonScope scope) {
        return new PersonDataSelection(jdbc.query(
                "SELECT operation_id, workspace_id FROM public.card_command_keys(ARRAY(" + feedbackIds
                        + ")) ORDER BY operation_id",
                CopyingPersonDataStore.bindings(scope, mapper, identities),
                (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                        "operation_id", Objects.requireNonNull(rs.getString(1)),
                        "workspace_id", Objects.requireNonNull(rs.getString(2))))));
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return List.of();
        return jdbc.query(
                "SELECT item::text FROM public.card_command_export(CAST(:keys AS jsonb)) item",
                keys(selection),
                (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
    }

    private Map<String, Object> keys(PersonDataSelection selection) {
        return Map.of(
                "keys",
                mapper.writeValueAsString(selection.rows().stream()
                        .map(PersonDataSelection.RowKey::columns)
                        .toList()));
    }

    @Override
    public int getOrder() {
        // Deleting either the page or the copy deletes the command through its composite foreign key.
        return -179;
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        if (!selection.rows().isEmpty()
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM public.card_command_export(CAST(:keys AS jsonb)))",
                        keys(selection),
                        Boolean.class))) {
            throw new IllegalStateException("A card command remains after its feedback was erased.");
        }
        return selection.rows().size();
    }
}
