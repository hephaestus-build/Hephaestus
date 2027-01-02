package de.tum.cit.aet.hephaestus.reviews.privacy.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/**
 * The part of Mentoring when Reviews delete checks: the words that a feedback plan copied from a check go before it.
 * Each call that writes runs in the caller's transaction, so it commits or rolls back with the caller's own deletes.
 * Only {@link #deleteExpiredRecords} runs in a transaction of its own.
 */
public interface FeedbackErasure {
    /** Deletes expired feedback records and responses to comments in this workspace. */
    void deleteExpiredRecords(long workspaceId, Instant cutoff);

    /**
     * Clears the places and the names that the feedback plans copied out of the statements about these problems. The
     * plans keep who was told and where. The caller holds the locks of the checks. It refuses to run without a
     * transaction.
     */
    void forgetWords(long workspaceId, Sighted sighted);

    /** After the Check locks, serialize a history decision with receipts and responses for this work. */
    void holdPlans(long workspaceId, Collection<Long> itemIds);

    /** The items that some checks are about, and the problems that they say something about. */
    record Sighted(Collection<Long> items, Collection<UUID> problems) {}

    /** Deletes the feedback on the practice pages of the workspace. It refuses to run without a transaction. */
    int deleteWorkspaceFeedback(long workspaceId);
}
