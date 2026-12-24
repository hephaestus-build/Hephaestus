package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Records that a check refused the last answer of a review's session. What the check said can quote the model's answer,
 * so it is not logged.
 */
final class ReviewCheckRefusals {
    private static final Logger log = LoggerFactory.getLogger(ReviewCheckRefusals.class);

    private final MentorCounts counts;

    ReviewCheckRefusals(MentorCounts counts) {
        this.counts = counts;
    }

    /**
     * A refused answer for the work: the request stores {@code CHECK_REFUSED} with the step that refused it, when the
     * commit answers the request. The counter counts only a stored step; the line also says when the commit did not
     * record it, as when a newer claim holds the attempt.
     */
    void work(UUID attemptId, long leaseEpoch, SealedReviewRef review, CheckRefusal reason, CommitResult result) {
        boolean stored = result instanceof CommitResult.WorkKept || answered(result);
        if (stored) counts.checkRefused(reason);
        write(
                attemptId,
                leaseEpoch,
                review,
                reason,
                result,
                stored
                        ? "The work place refused the mentor's answer; the request records why"
                        : "The work place refused the mentor's answer; the commit did not record it");
    }

    /** A refused page answer: the request stores {@code CHECK_REFUSED} without the step, so only the line names it. */
    void page(UUID attemptId, long leaseEpoch, SealedReviewRef review, CheckRefusal reason, CommitResult result) {
        write(
                attemptId,
                leaseEpoch,
                review,
                reason,
                result,
                answered(result)
                        ? "The practice page refused the mentor's answer; the request records the refusal"
                        : "The practice page refused the mentor's answer; the commit did not record it");
    }

    private static boolean answered(CommitResult result) {
        return result instanceof CommitResult.Settled settled && settled.end() == MentorAttempt.EndReason.ANSWERED;
    }

    private static void write(
            UUID attemptId,
            long leaseEpoch,
            SealedReviewRef review,
            CheckRefusal reason,
            CommitResult result,
            String message) {
        log.atWarn()
                .addKeyValue("event.name", "mentor.review.check_refused")
                .addKeyValue("workspace.id", review.workspaceId())
                .addKeyValue("review.id", review.reviewId())
                .addKeyValue("mentor.attempt.id", attemptId)
                .addKeyValue("mentor.attempt.epoch", leaseEpoch)
                .addKeyValue("mentor.check.refusal", reason.name())
                .addKeyValue(
                        "mentor.attempt.end_reason",
                        result instanceof CommitResult.Settled settled
                                ? settled.end().name()
                                : "NONE")
                .log(message);
    }
}
