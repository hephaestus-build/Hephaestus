package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRuntimeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewUsageDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewTraceContentDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String itemVersion,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewOrigin origin,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The event that started the review. Null when no event did.")
        @Nullable
        ItemEventDTO startedBy,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant completedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewStopReason stopReason,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Each planned practice once, also one that never started")
        List<ReviewPracticeDTO> practices,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String model,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The attempts to run the review") @Nullable
        ReviewRuntimeDTO runtime,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewCostDTO cost,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The model calls in detail; null for a personal review, whose calls can show what it"
                        + " observed")
        @Nullable
        ReviewUsageDTO usage,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewTraceResultsDTO results,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackAfterReviewDTO feedbackAfterReview,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The feedback that rests on the results shown. It never says how a person reacted.")
        ReviewTraceFeedbackDTO feedback) {
    public ReviewTraceContentDTO {
        practices = List.copyOf(practices);
    }
}
