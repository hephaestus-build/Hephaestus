package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.core.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes a developer's whole conversation in a workspace. A team discussion is not the developer's conversation, so it
 * stays. Callers authorize the developer before they call.
 */
@Service
@RequiredArgsConstructor
public class ConversationDeletions {
    private static final Logger log = LoggerFactory.getLogger(ConversationDeletions.class);

    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final ConversationRedaction redaction;
    private final PersonDataWriteFence writeFence;
    private final ConversationScopeFence scopeFence;
    private final PrivacyJournal journal;
    private final Clock clock;

    /**
     * Deletes every entry of the main conversation and its threads, with every copy of it and every answer derived from
     * it ({@link ConversationRedaction#deleteHistory}), and stops the turns that have not ended. The app then shows
     * the conversation as empty: it shows no entry created at or before the marker that this sets
     * ({@link Conversation#getClearedThrough}). Deleting again, with nothing left to show, changes nothing.
     */
    @Transactional
    public void delete(long workspaceId, long accountId) {
        ConversationService.holdWrite(writeFence, accountId);
        Optional<Conversation> found = conversations.findMain(workspaceId, accountId);
        if (found.isEmpty()) return;
        UUID mainId = found.get().getId();
        // The fence before the row lock, as a redaction takes them. Every append of the tree takes the main row
        // (ConversationEntryService.lockWithTree), so the ids read below are the entries that the marker covers.
        scopeFence.exclude(workspaceId, accountId);
        lock(workspaceId, mainId);
        // An erased question stays as a placeholder in the app until the marker hides it.
        boolean shown = entries.hasShownInTree(workspaceId, mainId);
        boolean redacted =
                redaction.deleteHistory(workspaceId, accountId, entries.findUnredactedIdsInTree(workspaceId, mainId));
        if (!shown && !redacted) {
            journal.confirmPending(
                    PrivacyJournalKind.CONVERSATION_DELETED,
                    Map.of("workspaceId", workspaceId, "accountId", accountId));
            return;
        }
        // The database keeps microseconds, so the marker and the journal fact name the same instant.
        Instant through = clock.instant().truncatedTo(ChronoUnit.MICROS);
        conversations.clearThrough(mainId, workspaceId, through);
        journal.record(
                PrivacyJournalKind.CONVERSATION_DELETED,
                Map.of("workspaceId", workspaceId, "accountId", accountId, "through", through));
        // The ids only, as for a deleted message.
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "conversation.deleted")
                .addKeyValue("workspace.id", workspaceId)
                .addKeyValue("account.id", accountId)
                .addKeyValue("conversation.id", mainId)
                .log("A developer's conversation was deleted"));
    }

    /**
     * Deletes again, after a restore, the entries of a conversation that its owner deleted through {@code through}:
     * those created at or before it. A later entry stays. A restore that lacks the conversation has nothing to delete.
     *
     * @return whether it changed the conversation
     */
    @Transactional
    public boolean deleteAgain(long workspaceId, long accountId, Instant through) {
        Optional<Conversation> found = conversations.findMain(workspaceId, accountId);
        if (found.isEmpty()) return false;
        UUID mainId = found.get().getId();
        scopeFence.exclude(workspaceId, accountId);
        lock(workspaceId, mainId);
        boolean redacted = redaction.deleteHistory(
                workspaceId, accountId, entries.findUnredactedIdsInTreeThrough(workspaceId, mainId, through));
        boolean marked = conversations.clearThrough(mainId, workspaceId, through) > 0;
        return redacted || marked;
    }

    private Conversation lock(long workspaceId, UUID conversationId) {
        return conversations
                .lockByIdAndWorkspaceId(conversationId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Conversation", conversationId.toString()));
    }
}
