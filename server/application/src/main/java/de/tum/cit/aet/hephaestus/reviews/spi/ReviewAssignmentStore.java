package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface ReviewAssignmentStore {
    /** The longest withholding detail, in characters, that {@link #withhold} and {@link #fail} store. */
    int MAX_WITHHOLDING_DETAIL = 1000;

    /**
     * Locks the review for the attempt that writes product proof for it, and says what the review is. The lock holds to
     * the end of the caller's transaction, so the writes of one attempt to the review's proof do not interleave.
     * Refused when the attempt no longer owns the review, or the review is not running, or someone asked to cancel it.
     */
    ReviewFence fence(long workspaceId, UUID reviewId, UUID jobId, int attempt);

    void bind(long workspaceId, UUID reviewId, UUID jobId, List<ReviewAssignmentId> assignments);

    /** The practices of the job whose membership an earlier attempt of the job already ended. */
    Set<Long> endedPractices(long workspaceId, UUID reviewId, UUID jobId);

    /** Whether a practice of this job saved results or a trial report. */
    boolean hasSavedResults(long workspaceId, UUID reviewId, UUID jobId);

    void capture(
            long workspaceId,
            UUID reviewId,
            UUID jobId,
            int attempt,
            @Nullable UUID copyId,
            List<ReviewCaptureDecision> decisions);

    void withhold(long workspaceId, ReviewAssignmentId assignment, CandidateRefusal reason, String message);

    /**
     * Ends a listed practice without a result. Only {@code jobId}, the invocation bound to it, may do so:
     * while it runs, and after it ends until its processing settles. The caller fences {@code jobId} on its lease and
     * attempt.
     */
    void fail(long workspaceId, ReviewAssignmentId assignment, UUID jobId, ReviewStopReason reason, String message);
}
