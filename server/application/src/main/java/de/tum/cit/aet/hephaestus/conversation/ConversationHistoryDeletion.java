package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConversationHistoryDeletion {
    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final PersonDataWriteFence writeFence;
    private final ConversationScopeFence scope;
    private final WorkspaceLocks workspaces;
    private final ConversationHistoryRemoval removal;
    private final ConversationRedaction redaction;
    private final ConversationClaims claims;
    private final PrivacyJournal journal;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /**
     * Deletes the developer's whole conversation, including its threads and turns. Copies and derived entries are
     * redacted before their sources go. The deletion and its recovery facts commit together.
     */
    @Transactional
    public void deleteConversation(long workspaceId, long accountId) {
        if (!writeFence.holdForAccountRecordWrite(accountId)) return;
        scope.exclude(workspaceId, accountId);
        workspaces.holdForErasure(List.of(workspaceId));
        Optional<Conversation> main = conversations.findVisibleMain(workspaceId, accountId);
        if (main.isEmpty()) return;
        Conversation root = main.get();
        List<UUID> treeIds = conversations.findTreeIds(workspaceId, accountId, root.getId());
        events.publishEvent(new ConversationLedgerEvents.TreeDeleting(workspaceId, treeIds));
        removal.fenceTree(workspaceId, accountId);
        closeClaims(workspaceId, treeIds);
        List<UUID> ids = entries.findIdsInTree(workspaceId, treeIds.toArray(UUID[]::new));
        var deletedIds = new LinkedHashSet<>(ids);
        deletedIds.addAll(redaction.redactDeletedTree(ids));
        deleteTree(root, treeIds);
        ConversationEntriesDeleted.legacy(workspaceId, List.copyOf(deletedIds), List.of(), List.of(root.getId()))
                .facts(ConversationEntriesDeleted.Reason.PERSON_DELETE)
                .forEach(refs -> journal.record(PrivacyJournalKind.CONVERSATION_ENTRIES_DELETED, refs));
    }

    /**
     * In recovery, empty only trees whose restored entries the journal lists. A restored conversation with an
     * unlisted entry keeps its place and any listed entries have already been redacted.
     */
    @Transactional
    public void deleteRestoredTrees(long workspaceId, List<UUID> conversationIds, Set<UUID> deletedEntryIds) {
        for (UUID id : conversationIds) {
            var found = conversations.findByIdAndWorkspaceId(id, workspaceId);
            if (found.isEmpty()) continue;
            Conversation root = found.get();
            long accountId = root.getAccountId();
            List<UUID> treeIds = conversations.findTreeIds(workspaceId, accountId, id);
            if (!deletedEntryIds.containsAll(entries.findIdsInTree(workspaceId, treeIds.toArray(UUID[]::new))))
                continue;
            scope.exclude(workspaceId, accountId);
            events.publishEvent(new ConversationLedgerEvents.TreeDeleting(workspaceId, treeIds));
            removal.fenceTree(workspaceId, accountId);
            closeClaims(workspaceId, treeIds);
            deleteTree(root, treeIds);
        }
    }

    private void closeClaims(long workspaceId, List<UUID> treeIds) {
        int size = ConversationEntriesDeleted.MAX_IDS;
        for (int from = 0; from < treeIds.size(); from += size) {
            var batch = treeIds.subList(from, Math.min(treeIds.size(), from + size));
            List<UUID> turnIds = turns.findIdsInConversations(workspaceId, batch);
            if (!turnIds.isEmpty()) claims.closeDeletedConversationClaims(workspaceId, turnIds);
        }
    }

    private void deleteTree(Conversation root, List<UUID> treeIds) {
        long workspaceId = root.getWorkspaceId();
        var _ = entries.deleteTreeEntries(workspaceId, treeIds.toArray(UUID[]::new));
        if (conversations.deleteEmptyConversations(workspaceId, List.of(root.getId())) != 1) {
            throw new IllegalStateException("The deleted conversation must be empty");
        }
        // The next conversation keeps the removal generation so neither old reads nor queued frames can
        // reappear.
        if (!root.isThread()) conversations.save(Conversation.afterDeletion(root, clock.instant()));
    }
}
