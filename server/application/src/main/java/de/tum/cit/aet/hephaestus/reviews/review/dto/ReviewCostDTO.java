package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageSnapshot;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** What a whole review cost. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewCostDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String costUsd,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean priced,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether costUsd counts the upper bound of a call whose usage was not measured, so the"
                        + " review cost at most costUsd")
        boolean includesUpperBound) {
    public static ReviewCostDTO from(ReviewUsageSnapshot usage) {
        return new ReviewCostDTO(
                usage.costUsd() == null ? null : usage.costUsd().toPlainString(),
                usage.priced(),
                usage.includesUpperBound());
    }
}
