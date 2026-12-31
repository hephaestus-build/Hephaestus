package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The mentor's part when Reviews delete results: the feedback that cites a result goes before it. Each call that writes
 * runs in the caller's transaction, so it commits or rolls back with the caller's own deletes. Only {@link
 * #deleteExpired} runs in transactions of its own.
 */
public interface FeedbackErasure {
    /**
     * Locks the feedback and its copies, and refuses while a copy of one of them may still be written. It also ends the
     * hold that their uncertain writes have on later sends to the same work, so call it before the feedback is deleted,
     * in the same transaction. It refuses to run without a transaction.
     */
    void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds);

    /**
     * The workspaces with feedback or kept copy locations whose retention ended at {@code cutoff} or earlier, in id
     * order.
     */
    List<Long> workspacesWithExpired(Instant cutoff);

    /**
     * Deletes expired copy locations and each quiet-edit lineage whose newest revision passed {@code cutoff}
     * (ADR 0184), and ends the hold of the lineage's uncertain writes. Each batch has its own transaction. A lineage
     * waits while a copy of one of its revisions may still be written, or one of its sends or thread changes has not
     * ended. The places of its copies outside Hephaestus stay for one more retention period (#5584).
     */
    void deleteExpired(long workspaceId, Instant cutoff);

    /**
     * Erases the feedback that cites any of {@code resultIds}, which the caller has locked in id order, each with its
     * whole quiet-edit lineage (ADR 0184), and returns the rows deleted. It locks and checks their copies as {@link
     * #requireAcknowledged} does and keeps where they are outside Hephaestus (#5584). Unless {@code cause} is {@link
     * ResultErasureCause#RETENTION}, it redacts the answers that showed the feedback in a conversation. It also does
     * {@link #forgetWords} for what the results sighted, even when no feedback cites them. It refuses to run without a
     * transaction.
     */
    int eraseBasedOn(long workspaceId, Collection<UUID> resultIds, Sighted sighted, ResultErasureCause cause);

    /**
     * Clears the places and the names that the feedback plans copied out of the statements about these problems. The
     * plans keep who was told and where. The caller holds the locks of the results. It refuses to run without a
     * transaction.
     */
    void forgetWords(long workspaceId, Sighted sighted);

    /** The items that some results are about, and the problems that they say something about. */
    record Sighted(Collection<Long> items, Collection<UUID> problems) {}

    /** {@link #requireAcknowledged} for all feedback of the workspace. It refuses to run without a transaction. */
    void requireWorkspaceAcknowledged(long workspaceId);

    /** Deletes all feedback of the workspace and returns the rows deleted. It refuses to run without a transaction. */
    int deleteWorkspaceFeedback(long workspaceId);
}
