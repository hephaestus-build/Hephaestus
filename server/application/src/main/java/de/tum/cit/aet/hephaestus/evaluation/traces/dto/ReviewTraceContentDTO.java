package de.tum.cit.aet.hephaestus.evaluation.traces.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewUsageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewWorkflowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeDTO;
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
                description = "The Workflows of the review and the reason for each withheld answer")
        List<ReviewWorkflowDTO> workflows,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The practices of a test")
        List<ReviewPracticeDTO> practices,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String model,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewCostDTO cost,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The model calls in detail; null for a personal review, whose calls can show what it"
                        + " observed")
        @Nullable
        ReviewUsageDTO usage,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TraceQuestionDTO> questions,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackAfterReviewDTO feedbackAfterReview,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The feedback that the review led to. It never says how a person reacted.")
        ReviewTraceFeedbackDTO feedback) {
    public ReviewTraceContentDTO {
        workflows = List.copyOf(workflows);
        practices = List.copyOf(practices);
        questions = List.copyOf(questions);
    }
}
