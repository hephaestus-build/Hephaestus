package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Where one practice stands in a review, as far as the reader may see it.")
public record ReviewLivePracticeDTO(
        @NonNull String slug,

        @Schema(description = "The practice's name in the version that the review uses") @NonNull
        String name,

        @NonNull ReviewPracticeStatus status,

        @Schema(description = "Why the practice was withheld or failed") @Nullable
        String reason,

        @Schema(description = "How many items the practice checks. Absent where the reader does not see the count")
        @Nullable
        Integer listed,

        @Schema(description = "How many of the listed items are finished. Absent where listed is absent") @Nullable
        Integer finished) {}
