package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import io.swagger.v3.oas.annotations.media.Schema;

/** The one state a status display shows for a practice of a review, from its status and how its items stand. */
@Schema(
        description = "The one state a status display shows for a practice of a review. RESULT_PENDING: the practice is"
                + " finished, as the review's progress counts it, and the review did not accept its result yet. It"
                + " does not say what the practice found, nor whether it found anything.")
public enum ReviewPracticeStage {
    QUEUED,
    READY,
    RUNNING,
    /** An attempt ended the practice. What came of it stays private until the review accepts it (ADR 0063). */
    RESULT_PENDING,
    DONE,
    WITHHELD,
    FAILED;

    /**
     * @param ended whether an attempt ended the practice, as {@link ReviewProgressDTO#practicesEnded} counts it
     * @param accepted whether the review accepted a result for each of its items
     */
    public static ReviewPracticeStage of(ReviewPracticeStatus status, boolean ended, boolean accepted) {
        return switch (status) {
            case DONE -> DONE;
            case WITHHELD -> WITHHELD;
            case FAILED -> FAILED;
            // The stored status of an ended practice moves only when the whole review ends.
            case QUEUED -> ended ? endedStage(accepted) : QUEUED;
            case READY -> ended ? endedStage(accepted) : READY;
            case RUNNING -> ended ? endedStage(accepted) : RUNNING;
        };
    }

    private static ReviewPracticeStage endedStage(boolean accepted) {
        return accepted ? DONE : RESULT_PENDING;
    }
}
