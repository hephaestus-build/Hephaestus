package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.privacy.counts.SmallCounts;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(
        description = "One stage's measurements. All three are null when the stage was measured on 1 to "
                + (SmallCounts.MINIMUM - 1)
                + " reviews or a part of the stage is withheld. A zero count is shown only when the stage is shown.")
public record ReviewTimingStageDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Long count,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Double medianSeconds,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Double p90Seconds) {}
