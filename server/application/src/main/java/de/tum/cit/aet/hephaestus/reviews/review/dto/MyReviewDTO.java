package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** One link to the reader's trace. A scan can have one link per file. */
public record MyReviewDTO(
        @NonNull UUID reviewId,
        @NonNull String itemId,
        @NonNull ProviderReference reference,
        @NonNull ReviewStatus status,
        @NonNull Instant createdAt) {}
