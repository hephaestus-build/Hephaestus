package de.tum.cit.aet.hephaestus.reviews.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The member's latest private review of the board that carries a source key. */
public record HostLatestPrivateReviewDTO(
        @Schema(
                description =
                        "Absent for a board without a review, an unknown key and another member's key: one answer.")
        @Nullable
        HostPrivateReviewSummaryDTO latest) {

    public record HostPrivateReviewSummaryDTO(
            @NonNull UUID reviewId, @NonNull Instant requestedAt) {}
}
