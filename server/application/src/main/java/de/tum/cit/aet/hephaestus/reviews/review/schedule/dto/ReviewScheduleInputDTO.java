package de.tum.cit.aet.hephaestus.reviews.review.schedule.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewCadence;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewScheduleInputDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String itemKind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewCadence cadence,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int lookbackDays,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled) {}
