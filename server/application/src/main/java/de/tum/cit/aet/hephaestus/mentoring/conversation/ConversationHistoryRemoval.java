package de.tum.cit.aet.hephaestus.mentoring.conversation;

import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.TurnRuns;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Fences the live copies that can read an owner's conversation tree, including sibling threads through search. */
@Component
@RequiredArgsConstructor
public class ConversationHistoryRemoval {

    private final ConversationRepository conversations;
    private final ConversationScopeFence scope;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final TurnRuns runs;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /**
     * Locks out claims and gateway writes, then cancels turns before locking the ledger.
     * The caller redacts the entries and the scope listener revokes sandboxes in this same transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean fence(long workspaceId, long accountId, List<UUID> entryIds) {
        scope.exclude(workspaceId, accountId);
        if (!entries.hasHistoryToRemove(workspaceId, accountId, entryIds.toArray(UUID[]::new))) return false;

        // The sandbox listener revokes before commit. The ledger delivers this change only on commit.
        events.publishEvent(new ConversationLedgerEvents.ScopeChanged(workspaceId, accountId));
        Instant now = clock.instant();
        List<UUID> queued = turns.findQueuedAsking(workspaceId, accountId, entryIds.toArray(UUID[]::new));
        List<ConversationTurn> affected = turns.lockForHistoryRemoval(workspaceId, accountId, queued);
        affected.forEach(turn -> turn.stopIfActive(now));
        turns.flush();
        // The receipt of a taken-back attempt settles the claims written up to this time, by the database's clock,
        // which wrote them. A host clock that trails it would leave a claim outside the window for good (#5449).
        Instant lostAt = turns.databaseClock();
        runs.cancel(
                workspaceId, affected.stream().map(ConversationTurn::getRunId).toList());
        for (ConversationTurn turn : affected) {
            events.publishEvent(ConversationLedgerEvents.TurnChanged.of(turn));
            Instant startedAt = turn.getStartedAt();
            if (startedAt != null) {
                events.publishEvent(new ConversationLedgerEvents.AttemptTakenBack(
                        workspaceId, turn.getId(), turn.getAttempt(), turn.getAdmission(), startedAt, lostAt));
            }
        }
        conversations.advanceScopeEpoch(workspaceId, accountId);
        events.publishEvent(new ConversationTurnWaits.SlotsChanged(workspaceId));
        return true;
    }

    /**
     * Moves the account's scope epoch when entries leave the app and none of them had words left to remove, so every
     * open reader reads the conversation again.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void readAgain(long workspaceId, long accountId) {
        events.publishEvent(new ConversationLedgerEvents.ScopeChanged(workspaceId, accountId));
        conversations.advanceScopeEpoch(workspaceId, accountId);
    }
}
