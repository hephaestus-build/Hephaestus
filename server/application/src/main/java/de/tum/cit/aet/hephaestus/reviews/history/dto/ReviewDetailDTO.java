package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewCheckCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewWorkflowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.RunOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.RunSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@JsonInclude(JsonInclude.Include.ALWAYS)
@NamedInterface(name = "run-records", propagate = false)
public record ReviewDetailDTO(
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

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Who requested the review. Null for a review that no person requested, and after the"
                        + " erasure of the person")
        @Nullable
        AccountRefDTO requestedBy,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID batchId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant orderedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewStopReason stopReason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewWorkflowDTO> workflows,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewPracticeDTO> practices,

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

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "When the first run of the review started. Null before the first start, for a personal"
                        + " review, and for a review that did not keep it")
        @Nullable
        Instant firstStartedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewCostDTO cost,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The model calls in detail; null for a personal review, whose calls can show what it"
                        + " observed")
        @Nullable
        ReviewUsageDTO usage,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewProgressDTO progress,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewVersionKind versionKind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewAudience audience,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewLiveDTO live,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RunOutcomeDTO> outcomes,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RunSummaryDTO> runs) {
    public ReviewDetailDTO {
        workflows = List.copyOf(workflows);
        practices = List.copyOf(practices);
    }
}
