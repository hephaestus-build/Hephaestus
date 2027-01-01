package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ChangeReviewReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record LastChangeReviewDTO(@Nullable ChangeReviewDTO change) {
    public record ChangeReviewDTO(
            long itemId,
            String title,
            @Nullable String url,
            Instant seenAt,
            String event,
            @Nullable UUID reviewId,
            @Nullable ReviewStatus status,
            @Nullable ChangeReviewReason reason,
            @Nullable LabelDTO explanation) {}
}
