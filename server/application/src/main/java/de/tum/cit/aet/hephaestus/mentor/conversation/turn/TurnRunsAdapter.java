package de.tum.cit.aet.hephaestus.mentor.conversation.turn;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLeaseLostException;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TurnRuns;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A turn's run ({@link TurnRuns}): one run per turn, keyed to its conversation, in the interactive band. One run of a
 * conversation is leased at a time, so a conversation answers its questions in order, and a digest of it waits too.
 */
@Component
@RequiredArgsConstructor
class TurnRunsAdapter implements TurnRuns {

    /** How long a stopped turn's holder may still end the turn with what it wrote. */
    private static final Duration GRACE = Duration.ofSeconds(30);

    /** How long a turn waits for a free Hephaestus once nothing of its conversation is ahead of it. */
    private static final Duration START_WAIT = Duration.ofMinutes(3);

    private final AgentRuns runs;
    private final Members members;

    private static String subject(UUID conversationId) {
        return "conversation:" + conversationId;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueue(long workspaceId, UUID conversationId, long ownerAccountId) {
        UUID run = runs.enqueue(
                        workspaceId, AgentRunKind.TURN, AgentRunBand.INTERACTIVE, subject(conversationId), START_WAIT)
                .id();
        return switch (members.tryHold(workspaceId, ownerAccountId)) {
            case ACTIVE -> run;
            case INACTIVE -> throw new EntityNotFoundException("Conversation", conversationId.toString());
            case BUSY -> throw new CannotAcquireLockException("The owner's membership changes now");
        };
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCurrent(long workspaceId, UUID turnId, UUID runId, int epoch) {
        try {
            runs.requireCurrent(new AgentRunFence(runId, workspaceId, epoch));
        } catch (StaleRunException stale) {
            ConversationLeaseLostException lost = new ConversationLeaseLostException(turnId, epoch);
            lost.initCause(stale);
            throw lost;
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void ended(long workspaceId, UUID runId, int epoch, ConversationTurn.Status outcome) {
        if (!runs.end(new AgentRunFence(runId, workspaceId, epoch), endReason(outcome)))
            throw new IllegalStateException("The turn's run ended under another claim while the turn was held");
    }

    private static AgentRunStopReason endReason(ConversationTurn.Status status) {
        return switch (status) {
            case DONE -> AgentRunStopReason.COMPLETED;
            case FAILED -> AgentRunStopReason.FAILED;
            case STOPPED -> AgentRunStopReason.CANCELLED;
            case QUEUED, RUNNING -> throw new IllegalArgumentException("An unfinished turn cannot end its run");
        };
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void stopped(long workspaceId, UUID runId, boolean wasRunning) {
        AgentRunRef run = new AgentRunRef(runId, workspaceId);
        if (wasRunning) runs.endBy(run, runs.conversationDeadlineClock().plus(GRACE));
        else runs.cancel(run);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancel(long workspaceId, List<UUID> runIds) {
        runs.cancel(workspaceId, runIds);
    }
}
