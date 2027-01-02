package de.tum.cit.aet.hephaestus.reviews.runs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewCheckCountsDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@JsonInclude(JsonInclude.Include.ALWAYS)
@NamedInterface(name = "run-records", propagate = false)
public record ReviewPracticeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceName,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, type = "string", pattern = "^[1-9][0-9]*$") @Nullable
        String practiceVersionId,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer number,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewPracticeStage status,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String reason,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "The practice's outcome counts; null for a personal review, whose checks are" + " private")
        @Nullable
        ReviewCheckCountsDTO checks) {}
