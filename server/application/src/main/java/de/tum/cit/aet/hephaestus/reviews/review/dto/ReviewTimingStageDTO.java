package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(description = "Measured samples. Median and p90 are absent without a measurement.")
public record ReviewTimingStageDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Long count,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Double medianSeconds,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Double p90Seconds) {}
