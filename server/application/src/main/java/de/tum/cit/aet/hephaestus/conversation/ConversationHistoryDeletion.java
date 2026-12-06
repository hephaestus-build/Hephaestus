package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ConversationHistoryDeletion {
    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final ConversationEntryService entryService;
    private final ConversationRedaction redaction;
    private final PrivacyJournal journal;

    /**
     * Deletes the developer's whole conversation in the workspace: every entry of its main conversation and its threads
     * that still holds words, with every copy of them and every entry derived from them. Its turns that have not ended
     * stop. Each batch is recorded for erasure recovery in the transaction that deletes it. Deleting it again changes
     * nothing.
     */
    @Transactional
    public void deleteConversation(long workspaceId, long accountId) {
        Optional<Conversation> main = conversations.findMain(workspaceId, accountId);
        if (main.isEmpty()) return;
        UUID mainId = main.get().getId();
        for (ConversationTurn turn : turns.findActiveInTree(workspaceId, mainId)) {
            turns.lockById(turn.getId()).ifPresent(entryService::stop);
        }
        List<UUID> ids = entries.findUnredactedIdsInTree(workspaceId, mainId);
        for (int from = 0; from < ids.size(); from += ConversationRedaction.REDACTION_BATCH) {
            List<UUID> batch = ids.subList(from, Math.min(ids.size(), from + ConversationRedaction.REDACTION_BATCH));
            if (!redaction.deleteHistory(workspaceId, accountId, batch)) return;
            ConversationEntriesDeleted.legacy(workspaceId, batch, List.of(), List.of())
                    .facts(ConversationEntriesDeleted.Reason.PERSON_DELETE)
                    .forEach(refs -> journal.record(PrivacyJournalKind.CONVERSATION_ENTRIES_DELETED, refs));
        }
    }
}
