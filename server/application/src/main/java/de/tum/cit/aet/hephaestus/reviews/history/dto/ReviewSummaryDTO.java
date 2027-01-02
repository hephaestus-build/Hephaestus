package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewCheckCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewWorkflowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewSummaryDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewContentState contentState,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewKind kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String itemVersion,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewOrigin origin,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStatus status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant completedAt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "When the review recorded its first check. Null while it has none.")
        @Nullable
        Instant sealedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ItemEventDTO startedBy,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID batchId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant orderedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewStopReason stopReason,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The Workflows of the review. Empty for a test, and unless contentState is SHOWN")
        List<ReviewWorkflowDTO> workflows,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The practices that a test tries. Empty for a review of work")
        List<ReviewPracticeDTO> practices,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "Answer counts for an operational review of work. Null for other reviews and hidden content")
        @Nullable
        ReviewCheckCountsDTO checks,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewFeedbackCountsDTO feedback,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackAfterReviewDTO feedbackAfterReview,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int jobCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int activeJobCount,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String model,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewProgressDTO progress,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewVersionKind versionKind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewAudience audience) {
    public ReviewSummaryDTO {
        workflows = List.copyOf(workflows);
        practices = List.copyOf(practices);
    }
}
