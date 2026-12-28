package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One current member and the reviews that took up that member's work in the period. */
public record MemberReviewActivityDTO(
        @NonNull AccountRefDTO account, @NonNull List<AttemptDTO> reviews) {
    public record AttemptDTO(
            @NonNull UUID reviewId,
            @NonNull Instant createdAt,
            @NonNull ReviewStatus status,
            @Nullable ItemRefDTO item) {}
}
