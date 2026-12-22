package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Where the copies of deleted feedback still hold the person's words outside Hephaestus (#5584). An erasure lists these
 * places as it lists the copies that still exist, and deletes the rows once they are resolved. A request spans
 * workspaces and keeps its account binding, so it reaches the rows only through the functions that compare the person:
 * the bound account, and the provider identities of the request.
 */
record FeedbackCopyLocationPersonDataStore(
        NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, PersonBindings bindings)
        implements PersonDataContributor {
    static final String STORE = "feedback_copy_location";

    private static final String PLACES = "public.person_feedback_copy_locations(CAST(:copies AS jsonb))";

    @Override
    public String store() {
        return STORE;
    }

    @Override
    public int getOrder() {
        // After every step that deletes the person's feedback.
        return -140;
    }

    /**
     * Live, so an erasure admitted before this store existed takes an empty selection for it, and goes on when the
     * person has no place. {@link #erase} still stops for a place that no selection listed.
     */
    @Override
    public boolean selectionMustStayUnchanged() {
        return false;
    }

    /** The key holds the locator, so a request that lists the place needs no second read of the row. */
    @Override
    public PersonDataSelection select(PersonScope scope) {
        return new PersonDataSelection(jdbc.query(
                "SELECT p.id, p.workspace_id, p.locator FROM " + PLACES + " p ORDER BY p.id",
                bindings.of(scope, mapper),
                (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                        "id", Long.toString(rs.getLong(1)),
                        "workspace_id", Long.toString(rs.getLong(2)),
                        "locator", Objects.requireNonNull(rs.getString(3))))));
    }

    /**
     * The place of the person's own feedback, as the export of its copy gave it. A place in a colleague's work, or of a
     * Slack reply, which can be in a colleague's DM, is only named by its keys.
     */
    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return List.of();
        return jdbc.query(
                "SELECT (jsonb_build_object('id', p.id, 'workspace_id', p.workspace_id)"
                        + " || CASE WHEN p.own AND NOT starts_with(p.locator, 'slack:') THEN jsonb_build_object("
                        + "'copy_id', p.copy_id, 'locator', p.locator, 'recorded_at', p.recorded_at)"
                        + " ELSE '{}'::jsonb END)::text FROM " + PLACES + " p WHERE p.id = ANY(:ids) ORDER BY p.id",
                ofRows(frozenScope, selection),
                (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
    }

    @Override
    public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
        return selection.rows().stream()
                .map(PersonDataSelection.RowKey::columns)
                .map(row -> new ExternalDelivery(
                        Long.parseLong(Objects.requireNonNull(row.get("workspace_id"))),
                        Objects.requireNonNull(row.get("locator"))))
                .distinct()
                .toList();
    }

    /** The Slack replies that Hephaestus can delete itself. */
    List<ExternalDelivery> deletableSlackReplies(PersonDataSelection selection) {
        return externalDeliveries(selection).stream()
                .filter(place -> SlackReplyDeletion.namesMessage(place.locator()))
                .toList();
    }

    /**
     * A place that came after the admission was never listed, for example of a copy that retention deleted since. The
     * step then stops, and a Resume lists the place.
     */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        long erased = selection.rows().isEmpty() ? 0 : erase("SELECT unnest(:ids)", ofRows(frozenScope, selection));
        if (!select(frozenScope).rows().isEmpty())
            throw new PersonDataSelectionIncomplete(
                    "Hephaestus deleted feedback with a copy outside Hephaestus after the"
                            + " erasure was admitted. The erasure's selection does not name that copy.");
        return erased;
    }

    /** Removes this person from the places of these copies, whose own erasure resolved them. */
    void forgetPerson(Collection<UUID> copyIds, PersonScope person) {
        if (copyIds.isEmpty()) return;
        var parameters = new HashMap<>(bindings.of(person, mapper));
        parameters.put("copyIds", new SqlArrayValue("uuid", copyIds.toArray()));
        erase("SELECT p.id FROM " + PLACES + " p WHERE p.copy_id = ANY(:copyIds)", parameters);
    }

    private long erase(String ids, Map<String, Object> parameters) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT public.erase_person_feedback_copy_locations(CAST(:copies AS jsonb), ARRAY(" + ids + "))",
                parameters,
                Long.class));
    }

    private Map<String, Object> ofRows(PersonScope person, PersonDataSelection selection) {
        var parameters = new HashMap<>(bindings.of(person, mapper));
        parameters.put(
                "ids",
                new SqlArrayValue(
                        "bigint",
                        selection.rows().stream()
                                .map(row -> Long.valueOf(
                                        Objects.requireNonNull(row.columns().get("id"))))
                                .toArray()));
        return parameters;
    }
}
