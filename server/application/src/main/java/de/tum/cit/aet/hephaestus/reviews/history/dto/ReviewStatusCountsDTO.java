package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.privacy.counts.SmallCounts;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(
        description = "Reviews by status. Queued and running counts are exact. A finished status count of 1 to "
                + (SmallCounts.MINIMUM - 1)
                + " reviews is null. If a review bucket has 1 to " + (SmallCounts.MINIMUM - 1)
                + " reviews, all finished status counts are null, including 0.")
public record ReviewStatusCountsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int queued,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int running,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer complete,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer partial,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer failed,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer cancelled) {}
