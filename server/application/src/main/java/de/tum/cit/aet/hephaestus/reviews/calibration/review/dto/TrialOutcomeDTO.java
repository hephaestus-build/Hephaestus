package de.tum.cit.aet.hephaestus.reviews.calibration.review.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What a trial's practice found, as admission accepted it. No observation records it. */
public record TrialOutcomeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ResultOutcome outcome,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String summary,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String explanation,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TrialProblemDTO> problems,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TrialCitationDTO> citations,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "What Hephaestus did not read of the work and of the other sources that the outcome names, as text to show."
                                + " Absent when it knows of nothing that it left out.")
        @Nullable
        String notRead) {}
