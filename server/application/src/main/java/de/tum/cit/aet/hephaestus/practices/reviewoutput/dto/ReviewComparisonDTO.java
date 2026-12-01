package de.tum.cit.aet.hephaestus.practices.reviewoutput.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.spi.Comparison;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/**
 * The problem changes between a team review and its baseline: the newest earlier closed review of the same setup and
 * item (ADR 0167 decision 6). {@code NOT_COMPARABLE} carries no problem: the version that either review read is no
 * longer available, the reader may not read one of them, or the baseline is not that review. {@code MIXED} carries the
 * problems of the practices that compare.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewComparisonDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID baselineReviewId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Comparison comparison,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewProblemChangeDTO> problems) {
    public ReviewComparisonDTO {
        problems = List.copyOf(problems);
        if (comparison == Comparison.NOT_COMPARABLE && !problems.isEmpty()) {
            throw new IllegalArgumentException("A comparison that is not possible names no problem");
        }
    }
}
