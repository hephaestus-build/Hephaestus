package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationCopySource;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationRedactionSeeds;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * Redacts Hephaestus's messages in another person's conversation that delivered feedback about this person, exactly as
 * the feedback ledger references them, with the answers that derive from them. The {@code feedback_copy} step redacts
 * the answers of a turn that claimed the feedback, when no receipt bound one (#5150). The conversation stays.
 */
final class ConversationFeedbackCopyPersonDataStore extends ConversationEntryPersonDataStore
        implements PersonConversationRedactionSeeds {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ConversationRedaction redaction;
    private final List<PersonConversationCopySource> sources;

    ConversationFeedbackCopyPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            ConversationRedaction redaction,
            List<PersonConversationCopySource> sources,
            AgentActions actions) {
        super(
                jdbc,
                mapper,
                "conversation_entry_feedback_copy",
                "FALSE",
                // The conversation is another person's, so a person export names each message without its words.
                "id,conversation_id,kind,created_at",
                -240,
                actions);
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.redaction = redaction;
        this.sources = List.copyOf(sources);
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        var references = sources.stream()
                .flatMap(source -> source.conversationCopies(person).stream())
                .distinct()
                .toList();
        if (references.isEmpty()) return new PersonDataSelection(List.of());
        var params = new HashMap<>(parameters(person, mapper));
        params.put("copies", mapper.writeValueAsString(references));
        var rows = jdbc.query("""
                SELECT e.id,e.workspace_id,c."workspaceId"
                FROM jsonb_to_recordset(CAST(:copies AS jsonb)) c("workspaceId" bigint,"entryId" uuid)
                JOIN conversation_entry e ON e.id=c."entryId"
                JOIN conversation m ON m.id=e.conversation_id
                WHERE NOT (m.account_id=:account) AND e.redacted_at IS NULL
                ORDER BY e.id
                """, params, (rs, row) -> {
            if (rs.getLong(2) != rs.getLong(3)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "A conversation copy has a different workspace. Correct the exact delivery reference of the"
                                + " copy.");
            }
            return new PersonDataSelection.RowKey(Map.of("id", Objects.requireNonNull(rs.getString(1))));
        });
        return new PersonDataSelection(rows.stream().distinct().toList());
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        redaction.redactWithDerived(answers(selection));
        return selection.rows().size();
    }

    /** The frozen answers in the owner's conversations, which {@link #erase} redacts with what derives from them (#5668). */
    @Override
    public ConversationRedactionSeed pendingConversationRedaction(
            PersonDataSelection selection, PersonScope frozenScope, long ownerAccountId) {
        var answers = answers(selection);
        if (answers.isEmpty()) return ConversationRedactionSeed.NONE;
        return ConversationRedactionSeed.withDerived(jdbc.query(
                """
                SELECT e.id FROM conversation_entry e
                JOIN conversation c ON c.id=e.conversation_id AND c.workspace_id=e.workspace_id
                WHERE e.id = ANY(:answers) AND c.account_id=:owner
                """,
                Map.of("answers", new SqlArrayValue("uuid", answers.toArray()), "owner", ownerAccountId),
                (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class))));
    }

    private static List<UUID> answers(PersonDataSelection selection) {
        return selection.rows().stream()
                .map(row -> UUID.fromString(Objects.requireNonNull(row.columns().get("id"))))
                .toList();
    }
}
