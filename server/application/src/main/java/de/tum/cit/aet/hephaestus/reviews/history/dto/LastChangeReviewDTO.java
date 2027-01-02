package de.tum.cit.aet.hephaestus.reviews.history.dto;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ChangeReviewReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record LastChangeReviewDTO(@Nullable ChangeReviewDTO change) {
    public record ChangeReviewDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long itemId,

            @NonNull String title,
            @Nullable String url,
            @NonNull Instant seenAt,
            @NonNull String event,
            @Nullable UUID reviewId,
            @Nullable ReviewStatus status,
            @Nullable ChangeReviewReason reason,
            @Nullable LabelDTO explanation) {}
}
