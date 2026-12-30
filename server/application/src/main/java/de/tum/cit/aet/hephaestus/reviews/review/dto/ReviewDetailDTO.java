package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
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
                description = "When the review recorded its first observation. Null while it has none.")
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

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewPracticeDTO> practices,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The review's outcome counts; null unless contentState is SHOWN, and for a"
                        + " personal review, whose observations are private")
        @Nullable
        ReviewResultCountsDTO results,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewFeedbackCountsDTO feedback,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FeedbackAfterReviewDTO feedbackAfterReview,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int jobCount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int activeJobCount,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String model,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The jobs of the review; null for a personal review, whose attempts can show what it"
                        + " observed, and after the jobs expired")
        @Nullable
        ReviewRuntimeDTO runtime,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewCostDTO cost,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The model calls in detail; null for a personal review, whose calls can show what it"
                        + " observed")
        @Nullable
        ReviewUsageDTO usage,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        GeneratedPathReviewDTO generatedPaths,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewProgressDTO progress,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewVersionKind versionKind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewAudience audience,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewCoverageDTO> coverage,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewChangeDTO change,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewLiveDTO live,

        @Schema(
                description =
                        "Issues of other repositories that the review did not read, while the capture is available.")
        List<String> linkedIssueNotes,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RunOutcomeDTO> outcomes,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RunSummaryDTO> runs) {
    public ReviewDetailDTO {
        practices = List.copyOf(practices);
        coverage = List.copyOf(coverage);
    }
}
