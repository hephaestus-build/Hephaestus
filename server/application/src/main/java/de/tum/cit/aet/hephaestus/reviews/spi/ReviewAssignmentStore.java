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

    /** Whether an invocation retains verified practices that still need its seal. */
    boolean hasStaged(long workspaceId, UUID reviewId, UUID jobId);

    /**
     * Records what capture decided. In a requested item review, a ready practice whose current result read the same
     * sources keeps that result instead of running.
     *
     * @param copyId the copy of the work that the ready practices are checked on; null when nothing was captured
     * @return the practices that reuse a result and must not run
     */
    Set<Long> capture(
            long workspaceId,
            UUID reviewId,
            UUID jobId,
            int attempt,
            @Nullable UUID copyId,
            List<ReviewCaptureDecision> decisions);

    /** The practices of this job that keep an earlier result: they do not run, and no later attempt runs them. */
    Set<Long> reusedPractices(long workspaceId, UUID reviewId, UUID jobId);

    void withhold(long workspaceId, ReviewAssignmentId assignment, CandidateRefusal reason, String message);

    /**
     * Ends a listed or staged practice without a result. Only {@code jobId}, the invocation bound to it, may do so:
     * while it runs, and after it ends until its processing settles. The caller fences {@code jobId} on its lease and
     * attempt.
     */
    void fail(long workspaceId, ReviewAssignmentId assignment, UUID jobId, ReviewStopReason reason, String message);
}
