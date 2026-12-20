package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Exports each message's own text. The quotes in the answer's links stay in the payload. Each answer that Hephaestus
 * posted in the person's own Slack DM is a copy outside Hephaestus (#5842).
 */
class ConversationEntryPersonDataStore extends JdbcPersonDataStore {
    /** The selected rows as t and the entries that the app can still show as e. */
    private static final String SHOWN_ENTRIES = "conversation_entry t JOIN conversation_entry e ON e.id = t.id"
            + " AND NOT " + ConversationEntryRepository.CLEARED;

    private final String projection;
    private final AgentActions actions;

    ConversationEntryPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            String store,
            String predicate,
            String columns,
            int order,
            AgentActions actions) {
        super(jdbc, mapper, store, "conversation_entry", predicate, columns, "id", "", order);
        this.actions = actions;
        this.projection = Stream.of(columns.split(","))
                        .map(column -> "'" + column + "',e." + column)
                        .collect(Collectors.joining(",", "jsonb_build_object(", ")"))
                + "::text";
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        // A deleted conversation has no entry to show, erased ones included, so an export leaves out the entries at or
        // before the marker of their tree. The predicate stays whole: erasure still removes those rows.
        return querySelected(projection, SHOWN_ENTRIES, selection).stream()
                .sorted(Comparator.comparing(row -> row.path("id").asString()))
                .toList();
    }

    /** The reply deletion store takes over each one that names a message; the administrator gets the others. */
    @Override
    public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
        var posted =
                querySelected(ConversationEntryRepository.POSTED_ROW, ConversationEntryRepository.POSTED, selection);
        var unlinked = querySelected(
                ConversationEntryRepository.UNLINKED_ROW, ConversationEntryRepository.UNLINKED, selection);
        return Stream.concat(
                        posted.stream().map(ConversationSlackReplyLocators::delivery),
                        ConversationSlackReplyLocators.unconfirmed(unlinked, actions).stream())
                .distinct()
                .toList();
    }
}
