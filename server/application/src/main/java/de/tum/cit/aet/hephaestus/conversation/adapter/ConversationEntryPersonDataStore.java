package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A store of {@code conversation_entry} rows whose export holds the words the app shows for each message
 * ({@code search_text}, {@link ConversationEntry#getSearchText}) as its {@code text}. The stored text alone misses the words
 * Hephaestus put in a link.
 */
class ConversationEntryPersonDataStore extends JdbcPersonDataStore {
    /** The selected rows as t and the entries that the app can still show as e. */
    private static final String SHOWN_ENTRIES = "conversation_entry t JOIN conversation_entry e ON e.id = t.id"
            + " AND e.created_at > COALESCE((SELECT m.cleared_through FROM conversation c0"
            + " JOIN conversation m ON m.id = COALESCE(c0.parent_conversation_id, c0.id)"
            + " WHERE c0.id = e.conversation_id), CAST('-infinity' AS timestamptz))";

    private final String projection;

    ConversationEntryPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            String store,
            String predicate,
            String columns,
            int order) {
        super(jdbc, mapper, store, "conversation_entry", predicate, columns, "id", "", order);
        this.projection = Stream.of(columns.split(","))
                        .map(column -> "'" + column + "'," + value(column))
                        .collect(Collectors.joining(",", "jsonb_build_object(", ")"))
                + "::text";
    }

    private static String value(String column) {
        return column.equals("text") ? "e.search_text" : "e." + column;
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        // A deleted conversation has no entry to show, erased ones included, so an export leaves out the entries at or
        // before the marker of their tree. The predicate stays whole: erasure still removes those rows.
        return querySelected(projection, SHOWN_ENTRIES, selection).stream()
                .sorted(Comparator.comparing(row -> row.path("id").asString()))
                .toList();
    }
}
