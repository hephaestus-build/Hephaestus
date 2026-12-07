package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.conversation.ConversationHistoryDeletion;
import de.tum.cit.aet.hephaestus.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erasure recovery deletes again the legacy conversation rows that a conversation delete removed. Only the listed rows
 * of the fact's workspace are touched: a purged workspace has none left, so its fact changes nothing.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationDeletionRecoveryAdapter implements RestoredConversationDeletions {
    private final ConversationEntryRepository entries;
    private final ConversationHistoryDeletion historyDeletion;
    private final ConversationRedaction redaction;

    @Override
    @Transactional
    public void deleteAgain(long workspaceId, List<UUID> entryIds, List<UUID> residueIds, List<UUID> conversationIds) {
        // The fact lists the final set, so no reader is added; every copy of a listed entry goes with it.
        int size = ConversationEntriesDeleted.MAX_IDS;
        for (int from = 0; from < entryIds.size(); from += size) {
            var batch = entryIds.subList(from, Math.min(entryIds.size(), from + size));
            redaction.redact(entries.findPresentIds(workspaceId, batch));
        }
        for (int from = 0; from < residueIds.size(); from += size) {
            var batch = residueIds.subList(from, Math.min(residueIds.size(), from + size));
            var _ = entries.clearDeletionResidues(workspaceId, batch);
        }
        if (!conversationIds.isEmpty())
            historyDeletion.deleteRestoredTrees(workspaceId, conversationIds, Set.copyOf(entryIds));
    }
}
