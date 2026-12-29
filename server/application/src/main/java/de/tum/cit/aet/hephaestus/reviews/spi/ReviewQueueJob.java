package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ReviewQueueJob(
        UUID jobId,
        UUID reviewId,
        long itemId,
        ReviewJobStatus status,
        boolean heldForBudget,
        Instant since,
        boolean composing,
        @Nullable String delayReason) {}
