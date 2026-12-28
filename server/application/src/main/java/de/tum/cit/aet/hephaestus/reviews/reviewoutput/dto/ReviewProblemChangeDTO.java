package de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * How one problem changed between a team review and its baseline. An absent problem belongs to the baseline. Any
 * other is the newer review's problem, with the baseline's problem it matched, if any.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewProblemChangeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ProblemBaselineState state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewProblemDTO problem,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID priorProblemId,

        @Schema(description = "The check also changed when this problem was proved absent.")
        boolean checkChanged) {}
