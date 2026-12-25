package de.tum.cit.aet.hephaestus.reviews.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** What the reader can learn about feedback, even for a review with no feedback text. */
@NamedInterface("review")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FeedbackAfterReviewDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Outcome work,

        @Schema(description = "The reader's own feedback, on personal routes only") @Nullable
        Outcome personal) {
    @NamedInterface("review")
    @Schema(name = "ReviewFeedbackOutcome", enumAsRef = true)
    public enum Outcome {
        FEEDBACK,
        PENDING,
        NO_FEEDBACK,
        NOT_WRITTEN,
        REVIEW_NOT_FINISHED,
        NEWER_REVIEW,
        WORK_CHANGED,
        OBSERVATIONS_ONLY,
        WORK_ONLY,
        PERSON_ONLY,
        NOTHING_TO_SAY,
        NOT_ENABLED,
        NO_LINKED_AUTHOR,
        PERSON_NOT_ELIGIBLE,
        WITHHELD,
        NO_LONGER_STORED
    }
}
