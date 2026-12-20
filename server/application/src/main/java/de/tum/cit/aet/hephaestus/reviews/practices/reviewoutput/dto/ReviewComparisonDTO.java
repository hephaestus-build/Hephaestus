package de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Comparison;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The problem changes between a team review and its baseline (ADR 0167 decision 6). The baseline ID is null if
 * there is no readable baseline to report. {@code FIRST_REVIEW} and {@code NOT_COMPARABLE} carry no problems.
 * {@code MIXED} carries the problems of the practices that compare.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewComparisonDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID baselineReviewId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Comparison comparison,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewProblemChangeDTO> problems) {
    public ReviewComparisonDTO {
        problems = List.copyOf(problems);
        if (comparison == Comparison.FIRST_REVIEW && (baselineReviewId != null || !problems.isEmpty())) {
            throw new IllegalArgumentException("A first review names no baseline or problems");
        }
        if (comparison == Comparison.NOT_COMPARABLE && !problems.isEmpty()) {
            throw new IllegalArgumentException("A comparison that is not possible names no problem");
        }
    }
}
