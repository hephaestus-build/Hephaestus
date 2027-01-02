package de.tum.cit.aet.hephaestus.reviews.privacy.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * The part of Mentoring when Reviews delete checks. A feedback plan has no words of a check, so none are left there.
 * Each call that writes runs in the caller's transaction, so it commits or rolls back with the caller's own deletes.
 * Only {@link #deleteExpiredRecords} runs in a transaction of its own.
 */
public interface FeedbackErasure {
    /**
     * The workspaces where the retention of something that Hephaestus said to a person, or of an answer to a comment,
     * ended at {@code cutoff} or earlier.
     */
    List<Long> workspacesWithExpiredRecords(Instant cutoff);

    /** Deletes those rows of the workspace. */
    void deleteExpiredRecords(long workspaceId, Instant cutoff);

    /** After the Check locks, serialize a history decision with receipts and responses for this work. */
    void holdPlans(long workspaceId, Collection<Long> itemIds);

    /** Deletes the feedback on each Profile in the workspace. It refuses to run without a transaction. */
    int deleteWorkspaceFeedback(long workspaceId);
}
