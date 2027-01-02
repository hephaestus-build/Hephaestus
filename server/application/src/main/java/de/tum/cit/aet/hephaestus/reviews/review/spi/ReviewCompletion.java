package de.tum.cit.aet.hephaestus.reviews.review.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record ReviewCompletion(
        ReviewStatus status,
        @Nullable ReviewStopReason reason,
        Instant completedAt,
        Instant orderedAt,
        boolean completedAndSealed) {
    public ReviewCompletion(
            ReviewStatus status, @Nullable ReviewStopReason reason, Instant completedAt, Instant orderedAt) {
        this(status, reason, completedAt, orderedAt, false);
    }
}
