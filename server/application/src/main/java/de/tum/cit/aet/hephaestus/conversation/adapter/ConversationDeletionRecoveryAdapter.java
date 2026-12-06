package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredConversationDeletions;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erasure recovery deletes again the legacy conversation rows that a conversation delete removed. Only the listed rows
 * of the fact's workspace are touched: a purged workspace has none left, so its fact changes nothing.
 */
@Component
@RequiredArgsConstructor
class ConversationDeletionRecoveryAdapter implements RestoredConversationDeletions {
    private final ConversationEntryRepository entries;
    private final ConversationRepository conversations;
    private final ConversationRedaction redaction;

    @Override
    @Transactional
    public void deleteAgain(long workspaceId, List<UUID> entryIds, List<UUID> residueIds, List<UUID> conversationIds) {
        // The fact lists the final set, so no reader is added; every copy of a listed entry goes with it.
        if (!entryIds.isEmpty()) redaction.redact(entries.findPresentIds(workspaceId, entryIds));
        if (!residueIds.isEmpty()) {
            var _ = entries.clearDeletionResidues(workspaceId, residueIds);
        }
        if (!conversationIds.isEmpty()) {
            var _ = conversations.deleteEmptyConversations(workspaceId, conversationIds);
        }
    }
}
