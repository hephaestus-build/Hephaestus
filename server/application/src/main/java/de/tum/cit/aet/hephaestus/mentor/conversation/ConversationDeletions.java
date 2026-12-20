package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    private final ConversationTurnRepository turns;
    private final ConversationRedaction redaction;
    private final PersonDataWriteFence writeFence;
    private final ConversationScopeFence scopeFence;
    private final PrivacyJournal journal;
    private final ConversationHistoryRemoval historyRemoval;

    /**
     * Deletes every entry of the main conversation and its threads, with every copy of it and every answer derived from
     * it ({@link ConversationRedaction#deleteHistory}), and stops the turns that have not ended. The app then shows
     * the conversation as empty: it hides the erased entries up to the marker that this sets
     * ({@link ConversationEntryRepository#CLEARED}).
     * Deleting again, with nothing left to show, changes nothing.
     */
    @Transactional
    public void delete(long workspaceId, long accountId) {
        ConversationService.holdWrite(writeFence, accountId);
        Optional<Conversation> found = conversations.findMain(workspaceId, accountId);
        if (found.isEmpty()) return;
        UUID mainId = found.get().getId();
        lockTree(workspaceId, accountId, mainId);
        // An erased question stays as a placeholder in the app until the marker hides it.
        boolean shown = entries.hasShownInTree(workspaceId, mainId);
        List<UUID> erased = entries.findUnredactedIdsInTree(workspaceId, mainId);
        boolean redacted = redaction.deleteHistory(workspaceId, accountId, erased);
        if (!shown && !redacted) {
            journal.confirmPending(
                    PrivacyJournalKind.CONVERSATION_DELETED,
                    Map.of("workspaceId", workspaceId, "accountId", accountId));
            return;
        }
        // Read after the erasure, on the clock that stamped it: everything erased by now is hidden.
        Instant through = turns.databaseClock();
        conversations.clearThrough(mainId, workspaceId, through);
        if (!redacted) historyRemoval.readAgain(workspaceId, accountId);
        // The ids name exactly what this delete erased. A time cannot: an account absorbed since a backup, whose older
        // entries this delete erased, is a separate account again after the restore.
        journal.record(
                PrivacyJournalKind.CONVERSATION_DELETED,
                Map.of("workspaceId", workspaceId, "accountId", accountId, "through", through, "entryIds", erased));
        // The ids only, as for a deleted message.
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "conversation.deleted")
                .addKeyValue("workspace.id", workspaceId)
                .addKeyValue("account.id", accountId)
                .addKeyValue("conversation.id", mainId)
                .addKeyValue("conversation.deleted_through", through)
                .log("A developer's conversation was deleted"));
    }

    /**
     * Deletes again, after a restore, what the developer's delete erased: the entries {@code entryIds}, under whichever
     * account the restore holds them, and no other entry. A fact written from the log events has no ids; it erases every
     * entry of the developer's conversation created at or before {@code through}. Both set the marker again. A restore
     * that lacks them has nothing to delete. This recovery stamps the erasures now, so the marker moves to now when the
     * restore lacked this delete or something was erased again.
     *
     * @return whether it changed anything
     */
    @Transactional
    public boolean deleteAgain(long workspaceId, long accountId, Instant through, @Nullable List<UUID> entryIds) {
        Optional<UUID> mainId = conversations.findMain(workspaceId, accountId).map(Conversation::getId);
        mainId.ifPresent(id -> lockTree(workspaceId, accountId, id));
        boolean redacted = false;
        if (entryIds != null) {
            var holders = entries.findUnredactedOwners(workspaceId, entryIds.toArray(UUID[]::new)).stream()
                    .collect(Collectors.groupingBy(
                            ConversationEntryRepository.UnredactedEntry::getAccountId,
                            Collectors.mapping(
                                    ConversationEntryRepository.UnredactedEntry::getId, Collectors.toList())));
            for (var holder : holders.entrySet()) {
                redacted |= redaction.deleteHistory(workspaceId, holder.getKey(), holder.getValue());
            }
        } else if (mainId.isPresent()) {
            redacted = redaction.deleteHistory(
                    workspaceId, accountId, entries.findUnredactedIdsInTreeThrough(workspaceId, mainId.get(), through));
        }
        boolean lacked = mainId.isPresent() && conversations.clearThrough(mainId.get(), workspaceId, through) > 0;
        if (mainId.isPresent() && (lacked || redacted)) {
            conversations.clearThrough(mainId.get(), workspaceId, turns.databaseClock());
        }
        return redacted || lacked;
    }

    /**
     * Takes the history fence, then the account's active turns in id order, then the tree's main row: turn before
     * conversation, as a turn's end and a Slack removal take them. Every append of the tree takes the main row
     * ({@link ConversationEntryService#lockWithTree}), so what is read after this stays as it is.
     */
    private void lockTree(long workspaceId, long accountId, UUID mainId) {
        scopeFence.exclude(workspaceId, accountId);
        turns.lockActiveByWorkspaceIdAndAccountId(workspaceId, accountId);
        var _ = conversations
                .lockByIdAndWorkspaceId(mainId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Conversation", mainId.toString()));
    }
}
