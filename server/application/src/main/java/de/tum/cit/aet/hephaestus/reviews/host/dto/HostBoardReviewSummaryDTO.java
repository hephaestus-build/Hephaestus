package de.tum.cit.aet.hephaestus.reviews.host.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.BoardReviewReads.BoardReview;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackReads.Written;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One review of a board, with the feedback that the Mentor wrote from it. */
public record HostBoardReviewSummaryDTO(
        @NonNull UUID reviewId,
        @NonNull Instant createdAt,
        @NonNull String statusText,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "True once nothing more comes: the review has closed and the Mentor writes no feedback"
                        + " from it any more. A host then stops reading it again.")
        boolean closed,

        @Schema(description = "Absent while there is none. A closed review without it has only its observations.")
        @Nullable
        HostBoardFeedbackDTO feedback,

        @NonNull ProviderReference reference) {

    public static HostBoardReviewSummaryDTO from(BoardReview review) {
        return new HostBoardReviewSummaryDTO(
                review.reviewId(),
                review.createdAt(),
                HostBoardReviewDTO.text("status", review.status().name()),
                !review.open(),
                review.feedback() == null ? null : HostBoardFeedbackDTO.from(review.feedback()),
                review.reference());
    }

    /** One piece of feedback for everybody who opens the board. */
    public record HostBoardFeedbackDTO(
            @NonNull UUID feedbackId,
            @NonNull String text,
            @NonNull Instant writtenAt,

            @Schema(description = "The observations of the review that the feedback rests on, in its order.") @NonNull
            List<UUID> observationIds) {
        static HostBoardFeedbackDTO from(Written written) {
            return new HostBoardFeedbackDTO(written.id(), written.body(), written.writtenAt(), written.cited());
        }
    }
}
