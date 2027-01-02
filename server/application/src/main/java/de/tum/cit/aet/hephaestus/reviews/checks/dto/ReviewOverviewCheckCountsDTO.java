package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.privacy.counts.SmallCounts;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(description = "Checks by outcome. A count read from 1 to " + (SmallCounts.MINIMUM - 1) + " reviews is null")
public record ReviewOverviewCheckCountsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer met,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer partlyMet,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer notMet,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer doesNotApply,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer couldNotDetermine,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer answered) {}
