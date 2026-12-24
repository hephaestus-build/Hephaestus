package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SilenceReason;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The person's records of what Hephaestus said after a review. A request spans workspaces and keeps its account
 * binding, so it reaches the records only through the functions that compare the bound account.
 */
record ReviewFeedbackPersonDataStore(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper)
        implements PersonDataContributor {
    @Override
    public String store() {
        return "review_feedback";
    }

    @Override
    public int getOrder() {
        // After the feedback (-180), whose writers lock it before this record.
        return -179;
    }

    /** Live: a review that ends or a text that is written after the admission changes the records. */
    @Override
    public boolean selectionMustStayUnchanged() {
        return false;
    }

    @Override
    public PersonDataSelection select(PersonScope scope) {
        return new PersonDataSelection(jdbc.query(
                "SELECT f.id, f.workspace_id FROM public.person_review_feedback() f ORDER BY f.id",
                (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                        "id", Objects.requireNonNull(rs.getString(1)),
                        "workspace_id", Long.toString(rs.getLong(2))))));
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return List.of();
        return jdbc.query(
                "SELECT jsonb_build_object('id', f.id, 'workspace_id', f.workspace_id, 'review_id', f.review_id,"
                        + " 'state', f.state, 'reason', f.reason, 'changed_at', f.changed_at)::text"
                        + " FROM public.person_review_feedback() f WHERE f.id = ANY(:ids) ORDER BY f.id",
                Map.of(
                        "ids",
                        new SqlArrayValue(
                                "uuid",
                                selection.rows().stream()
                                        .map(row -> row.columns().get("id"))
                                        .toArray())),
                (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
    }

    /** Deletes every record of the person, also one that came after the admission. */
    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return erase(jdbc);
    }

    /** Deletes the records of the bound account. An open record of the work of these reviews ends. */
    static long erase(NamedParameterJdbcTemplate jdbc) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT public.erase_person_review_feedback(:reason)",
                Map.of("reason", SilenceReason.NO_FEEDBACK.name()),
                Long.class));
    }
}
