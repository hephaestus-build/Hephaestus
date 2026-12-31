package de.tum.cit.aet.hephaestus.mentoring.conversation.spi;

import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationLeaseLostException;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurn;
import java.util.List;
import java.util.UUID;

/**
 * The run that leases a turn's work: who may drive the turn now, under which epoch, and until when. The ledger owns
 * the turn; the agent runtime owns its run and implements this port. Every call runs in the caller's transaction,
 * after the caller locked the turn, so the turn and its run move together.
 */
public interface TurnRuns {

    /**
     * Queues the run of a new turn of the conversation, and returns its id. It holds the owner's membership until the
     * caller's transaction ends (ADR 0134). So the caller takes the time of the question from the database
     * after this call, and every later leave has a later time than the question.
     *
     * @throws de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException when the owner is no longer a member
     * @throws org.springframework.dao.CannotAcquireLockException when another transaction changes the membership now.
     *     Nothing is stored, and the owner can ask again
     */
    UUID enqueue(long workspaceId, UUID conversationId, long ownerAccountId);

    /**
     * Holds the run under {@code epoch} until the caller's transaction ends.
     *
     * @throws ConversationLeaseLostException when that claim no longer holds the run
     */
    void requireCurrent(long workspaceId, UUID turnId, UUID runId, int epoch);

    /** Ends the run of a turn whose holder ended it under {@code epoch}; the caller checked the claim before. */
    void ended(long workspaceId, UUID runId, int epoch, ConversationTurn.Status outcome);

    /**
     * A queued turn stopped: its run ends, since nothing ran. A running turn stopped: its run may still be renewed for
     * a grace period, so the holder can end the turn with what it wrote, and then the server ends it.
     */
    void stopped(long workspaceId, UUID runId, boolean wasRunning);

    /** Ends the runs in turn lock order, with no grace for their holders to store answers. */
    void cancel(long workspaceId, List<UUID> runIds);
}
