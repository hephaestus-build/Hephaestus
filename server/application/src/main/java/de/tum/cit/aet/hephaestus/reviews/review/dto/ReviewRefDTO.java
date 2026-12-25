package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.PracticeLabels;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ReviewRefDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewKind kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,

        @Nullable String itemVersion,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewOrigin origin,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStatus status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,

        @Nullable Instant completedAt,
        @Nullable FeedbackAfterReviewDTO feedbackAfterReview,
        LabelDTO originLabel,
        LabelDTO statusLabel) {

    public ReviewRefDTO(
            UUID id,
            ReviewKind kind,
            ItemRefDTO item,
            @Nullable String itemVersion,
            ReviewOrigin origin,
            ReviewStatus status,
            Instant createdAt,
            @Nullable Instant completedAt,
            @Nullable FeedbackAfterReviewDTO feedbackAfterReview) {
        this(
                id,
                kind,
                item,
                itemVersion,
                origin,
                status,
                createdAt,
                completedAt,
                feedbackAfterReview,
                PracticeLabels.reviewOrigin(origin),
                PracticeLabels.reviewStatus(status));
    }
}
