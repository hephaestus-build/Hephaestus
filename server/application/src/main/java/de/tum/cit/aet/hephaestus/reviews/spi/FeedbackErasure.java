package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The mentor's part when Reviews delete results: the feedback that cites a result goes before it, and the advice written
 * from it loses its text. Each call that writes runs in the caller's transaction, so it commits or rolls back with the
 * caller's own deletes.
 */
public interface FeedbackErasure {
    /**
     * Locks the feedback and its copies, and refuses while a copy of one of them may still be written. It also ends the
     * hold that their uncertain writes have on later sends to the same work, so call it before the feedback is deleted,
     * in the same transaction. It refuses to run without a transaction.
     */
    void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds);

    /** Call it before the results are deleted. It locks them in id order and refuses to run without a transaction. */
    void beforeResultsDeleted(long workspaceId, Collection<UUID> resultIds, AdviceStaleCause cause);

    /** The workspaces with feedback whose retention ended at {@code cutoff} or earlier, in id order. */
    List<Long> workspacesWithExpired(Instant cutoff);

    /**
     * Deletes up to {@code limit} pieces of expired feedback that no unresolved copy holds, ends the hold of their
     * uncertain writes, and returns how many it found. The caller owns the transaction and calls again, in a new one,
     * while the answer equals the limit. It refuses to run without a transaction.
     */
    int eraseExpired(long workspaceId, Instant cutoff, int limit);

    /**
     * Erases the feedback that cites any of {@code resultIds}, which the caller has locked in id order, and returns the
     * rows deleted. It locks and checks their copies as {@link #requireAcknowledged} does, runs {@link
     * #beforeResultsDeleted}, and, unless {@code cause} is {@link AdviceStaleCause#RETENTION}, redacts the answers that
     * showed the feedback in a conversation. It refuses to run without a transaction.
     */
    int eraseBasedOn(long workspaceId, Collection<UUID> resultIds, AdviceStaleCause cause);

    /** {@link #requireAcknowledged} for all feedback of the workspace. It refuses to run without a transaction. */
    void requireWorkspaceAcknowledged(long workspaceId);

    /** Deletes all feedback of the workspace and returns the rows deleted. It refuses to run without a transaction. */
    int deleteWorkspaceFeedback(long workspaceId);
}
