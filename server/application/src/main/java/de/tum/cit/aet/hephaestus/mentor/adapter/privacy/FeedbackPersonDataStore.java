package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackLineageSql;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Rows of the person's feedback. A quiet-edit lineage goes as one, so the store selects the rows of every revision
 * (ADR 0184 rule 6). A revision that only its lineage selects is another developer's and holds nothing of the person,
 * so an export names its rows by their keys alone.
 */
class FeedbackPersonDataStore extends CopyingPersonDataStore {
    private static final String KEYS = "id,workspace_id";

    private final NamedParameterJdbcTemplate jdbc;
    private final String table;
    private final String personsOwn;

    /** {@code feedbackId} names the feedback of row {@code t}; {@code personsFeedback} selects the ids of their feedback. */
    FeedbackPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonBindings bindings,
            String store,
            String table,
            String feedbackId,
            String personsFeedback,
            String columns,
            int order) {
        super(
                jdbc,
                mapper,
                bindings,
                store,
                table,
                feedbackId + " IN " + lineagesOf(personsFeedback),
                columns,
                KEYS,
                "",
                order);
        this.jdbc = jdbc;
        this.table = table;
        this.personsOwn = feedbackId + " IN(" + personsFeedback + ")";
    }

    /** The ids of every revision in the lineages of these feedback. */
    static String lineagesOf(String feedbackIds) {
        return FeedbackLineageSql.OF + feedbackIds + FeedbackLineageSql.END;
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return List.of();
        var own = Set.copyOf(jdbc.queryForList(
                "SELECT t.id::text FROM " + table + " t WHERE " + personsOwn, bindings(frozenScope), String.class));
        var exported =
                exportOwn(only(selection, row -> own.contains(row.columns().get("id"))), frozenScope);
        var keys = querySelected(
                "jsonb_build_object('id',t.id,'workspace_id',t.workspace_id)::text",
                table + " t",
                only(selection, row -> !own.contains(row.columns().get("id"))));
        return Stream.concat(exported.stream(), keys.stream()).toList();
    }

    List<JsonNode> exportOwn(PersonDataSelection selection, PersonScope scope) {
        return super.export(selection, scope);
    }

    private static PersonDataSelection only(PersonDataSelection selection, Predicate<PersonDataSelection.RowKey> rows) {
        return new PersonDataSelection(selection.rows().stream().filter(rows).toList());
    }
}
