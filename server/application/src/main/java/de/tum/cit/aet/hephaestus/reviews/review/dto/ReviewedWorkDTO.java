package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The latest attempt on one item and what it found for the person who owns the work. */
public record ReviewedWorkDTO(
        @NonNull String itemId,
        @Nullable ItemRefDTO item,
        @NonNull UUID reviewId,
        @NonNull ReviewStatus status,
        @NonNull Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attempts,
        @NonNull List<FindingDTO> results,
        @NonNull List<DeliveryDTO> feedback) {
    public record FindingDTO(
            @NonNull UUID id,
            @Nullable String practice,
            @NonNull ResultOutcome outcome) {}

    public record DeliveryDTO(
            @NonNull UUID id,
            @NonNull FeedbackDestination destination,
            @NonNull Instant deliveredAt) {}
}
