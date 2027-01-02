package de.tum.cit.aet.hephaestus.reviews.runs.dto;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewPracticeStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** The one state a status display shows for a practice of a review, from its status and how its items stand. */
@Schema(
        description = "The one state a status display shows for a practice of a review. A practice is DONE or"
                + " WITHHELD as soon as it ended, while the review can still run.")
public enum ReviewPracticeStage {
    QUEUED,
    READY,
    RUNNING,
    DONE,
    WITHHELD,
    FAILED;

    public static ReviewPracticeStage of(
            ReviewPracticeStatus status, ReviewItemRepository.@Nullable PracticeCounts counts) {
        boolean ended = counts != null && counts.getEnded();
        boolean judged = counts != null && counts.getReviewed() > 0;
        return switch (status) {
            case DONE -> DONE;
            case WITHHELD -> WITHHELD;
            case FAILED -> FAILED;
            // The stored status of an ended practice moves only when the whole review ends.
            case QUEUED -> ended ? endedStage(judged) : QUEUED;
            case READY -> ended ? endedStage(judged) : READY;
            case RUNNING -> ended ? endedStage(judged) : RUNNING;
        };
    }

    private static ReviewPracticeStage endedStage(boolean judged) {
        return judged ? DONE : WITHHELD;
    }
}
