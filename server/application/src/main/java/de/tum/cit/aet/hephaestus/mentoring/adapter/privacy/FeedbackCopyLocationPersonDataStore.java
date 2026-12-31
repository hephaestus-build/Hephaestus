package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Where the account received Slack answers and where deleted feedback still has copies (#5584). An erasure lists these
 * places as it lists the copies that still exist, and deletes the rows once they are resolved. A request spans
 * workspaces and keeps its account binding, so it reaches the rows only through the functions that compare the person:
 * the bound account, and the provider identities of the request.
 */
record FeedbackCopyLocationPersonDataStore(
        NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, PersonBindings bindings)
        implements PersonDataCatalog.Store {
    static final String STORE = "feedback_copy_location";

    private static final String PLACES = "public.person_feedback_copy_locations(CAST(:copies AS jsonb))";

    @Override
    public String store() {
        return STORE;
    }

    /**
     * Live: a place that appears after the preview does not refuse the confirmation. {@link #erase} still stops for a
     * place that no selection listed.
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
     * Only the account's own answers have no deletion date. A Slack copy of deleted feedback can name a colleague's
     * DM even when the account owns the feedback. Export only the keys for those copies and for a colleague's work.
     */
    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return List.of();
        return jdbc.query(
                "SELECT (jsonb_build_object('id', p.id, 'workspace_id', p.workspace_id)"
                        + " || CASE WHEN p.own AND p.recorded_at IS NULL THEN jsonb_build_object("
                        + "'question_id', p.copy_id, 'locator', p.locator)"
                        + " WHEN p.own AND NOT starts_with(p.locator, 'slack:') THEN jsonb_build_object("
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
        erase(
                "SELECT p.id FROM " + PLACES + " p WHERE p.recorded_at IS NOT NULL AND p.copy_id = ANY(:copyIds)",
                parameters);
    }

    /** Removes the locations of the person's own answers that match. */
    void forgetAnswers(PersonScope person, Predicate<ExternalDelivery> settled) {
        var parameters = new HashMap<>(bindings.of(person, mapper));
        var ids = jdbc
                .query(
                        "SELECT p.id, p.workspace_id, p.locator FROM " + PLACES + " p WHERE p.recorded_at IS NULL",
                        parameters,
                        (rs, row) -> Map.entry(
                                rs.getLong(1),
                                new ExternalDelivery(rs.getLong(2), Objects.requireNonNull(rs.getString(3)))))
                .stream()
                .filter(answer -> settled.test(answer.getValue()))
                .map(Map.Entry::getKey)
                .toArray();
        if (ids.length == 0) return;
        parameters.put("ids", new SqlArrayValue("bigint", ids));
        erase("SELECT unnest(:ids)", parameters);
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
