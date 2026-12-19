package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The mentor's part when Reviews delete results: the feedback that cites a result goes before it, and the advice written
 * from it loses its text. Each call that writes runs in the caller's transaction, so it commits or rolls back with the
 * caller's own deletes. Only {@link #deleteExpired} runs in transactions of its own.
 */
public interface FeedbackErasure {
    /**
     * Locks the feedback and its copies, and refuses while a copy of one of them may still be written. It also ends the
     * hold that their uncertain writes have on later sends to the same work, so call it before the feedback is deleted,
     * in the same transaction. It refuses to run without a transaction.
     */
    void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds);

    /**
     * Locks the whole quiet-edit lineages of these feedback in the caller's transaction and returns every revision, for
     * the caller to delete together (ADR 0184). Refuses while a copy of one may still be written. It also ends the
     * hold that their uncertain writes have on later sends to the same work, so the caller deletes every revision in
     * the same transaction.
     */
    List<UUID> lockForErasure(long workspaceId, Collection<UUID> feedbackIds);

    /** Call it before the results are deleted. It locks them in id order and refuses to run without a transaction. */
    void beforeResultsDeleted(long workspaceId, Collection<UUID> resultIds, AdviceStaleCause cause);

    /** The workspaces with feedback whose retention ended at {@code cutoff} or earlier, in id order. */
    List<Long> workspacesWithExpired(Instant cutoff);

    /**
     * Deletes each quiet-edit lineage whose newest revision passed {@code cutoff}, in transactions of its own
     * (ADR 0184), and ends the hold of its uncertain writes. A lineage waits while a copy of one of its revisions may
     * still be written, or one of its sends or thread changes has not ended.
     */
    void deleteExpired(long workspaceId, Instant cutoff);
}
