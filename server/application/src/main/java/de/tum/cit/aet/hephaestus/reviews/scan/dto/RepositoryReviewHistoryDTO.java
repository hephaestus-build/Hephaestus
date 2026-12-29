package de.tum.cit.aet.hephaestus.reviews.scan.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record RepositoryReviewHistoryDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        LastRepositoryReviewDTO lastReview) {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record LastRepositoryReviewDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            Instant createdAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ReviewStatus status,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Distinct files listed across practices")
            @Nullable
            Long files,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
            ReviewCostDTO cost) {}
}
