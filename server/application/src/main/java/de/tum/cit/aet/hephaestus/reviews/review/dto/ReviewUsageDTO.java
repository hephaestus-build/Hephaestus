package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** The model calls of a review in detail. What they cost stands in {@link ReviewCostDTO}. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewUsageDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long calls,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long inputTokens,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long outputTokens,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewUsageAttemptDTO> attempts) {
    public ReviewUsageDTO {
        attempts = attempts == null ? null : List.copyOf(attempts);
    }
}
