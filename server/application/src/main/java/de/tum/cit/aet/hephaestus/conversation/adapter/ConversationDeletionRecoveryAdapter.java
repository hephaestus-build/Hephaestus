package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredConversationDeletions;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erasure recovery deletes again the legacy conversation rows that a conversation delete removed. Only the listed rows
 * of the fact's workspace are touched: a purged workspace has none left, so its fact changes nothing.
 */
@Component
class ConversationDeletionRecoveryAdapter implements RestoredConversationDeletions {
    private final NamedParameterJdbcTemplate jdbc;
    private final ConversationRedaction redaction;

    ConversationDeletionRecoveryAdapter(NamedParameterJdbcTemplate jdbc, ConversationRedaction redaction) {
        this.jdbc = jdbc;
        this.redaction = redaction;
    }

    @Override
    @Transactional
    public void deleteAgain(
            long workspaceId, List<UUID> entryIds, List<UUID> residueIds, List<UUID> conversationIds) {
        // The fact lists the final set, so no reader is added; every copy of a listed entry goes with it.
        List<UUID> entries = presentEntries(workspaceId, entryIds);
        if (!entries.isEmpty()) redaction.redact(entries);
        if (!residueIds.isEmpty()) {
            var _ = jdbc.update("""
                    UPDATE conversation_entry SET text = '', search_text = '', payload = NULL, request_id = NULL
                    WHERE workspace_id = :workspace AND id IN (:ids)
                    """, Map.of("workspace", workspaceId, "ids", residueIds));
        }
        if (!conversationIds.isEmpty()) {
            var _ = jdbc.update("""
                    DELETE FROM conversation c
                    WHERE c.workspace_id = :workspace AND c.id IN (:ids)
                      AND NOT EXISTS (SELECT 1 FROM conversation_entry e WHERE e.conversation_id = c.id)
                    """, Map.of("workspace", workspaceId, "ids", conversationIds));
        }
    }

    private List<UUID> presentEntries(long workspaceId, List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query(
                "SELECT id FROM conversation_entry WHERE workspace_id = :workspace AND id IN (:ids) ORDER BY id",
                Map.of("workspace", workspaceId, "ids", ids),
                (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class)));
    }
}
