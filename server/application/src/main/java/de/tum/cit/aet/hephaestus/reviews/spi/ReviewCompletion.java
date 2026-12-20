package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record ReviewCompletion(
        ReviewStatus status, @Nullable ReviewStopReason reason, Instant completedAt, Instant orderedAt) {}
