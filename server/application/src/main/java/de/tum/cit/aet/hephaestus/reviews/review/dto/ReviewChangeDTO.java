package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * How a review differs from its baseline, the newest earlier closed review of the same setup and item (ADR 0167
 * decision 6). The two sides are independent: one commit that other practices review is the same version with a changed
 * setup.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewChangeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID baselineReviewId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewDifference version,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewDifference setup) {}
