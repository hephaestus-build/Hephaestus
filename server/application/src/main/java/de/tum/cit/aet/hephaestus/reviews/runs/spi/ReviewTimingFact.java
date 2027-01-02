package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * @param feedbackStoredAt when the review stored the Finding that its first comment tells. The review can still run then
 */
public record ReviewTimingFact(
        UUID reviewId,
        ReviewOrigin origin,
        Instant createdAt,
        @Nullable Instant eventAt,
        @Nullable Instant completedAt,
        @Nullable Instant feedbackStoredAt,
        @Nullable Instant firstAutomaticPostedAt,
        @Nullable Instant mergedAt,
        boolean finished,
        boolean startedByMerge) {}
