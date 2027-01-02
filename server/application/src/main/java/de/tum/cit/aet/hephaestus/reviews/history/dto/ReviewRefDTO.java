package de.tum.cit.aet.hephaestus.reviews.history.dto;

import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.PracticeLabels;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "run-records", propagate = false)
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
