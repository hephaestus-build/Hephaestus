package de.tum.cit.aet.hephaestus.reviews.history.dto;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** One link to the reader's trace. */
public record MyReviewDTO(
        @NonNull UUID reviewId,
        @NonNull String itemId,
        @NonNull ProviderReference reference,
        @NonNull ReviewStatus status,
        @NonNull Instant createdAt) {}
