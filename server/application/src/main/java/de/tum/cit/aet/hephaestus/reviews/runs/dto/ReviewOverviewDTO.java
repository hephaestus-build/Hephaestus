package de.tum.cit.aet.hephaestus.reviews.runs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewOverviewCheckCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.TimeBucketSize;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(
        description = "Counts for one window. 0 is shown when its group is shown."
                + " Every count in a withheld group is null, including 0. Queued and running counts are exact."
                + " Checks leave out personal reviews.")
public record ReviewOverviewDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant from,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant to,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) TimeBucketSize bucket,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStatusCountsDTO reviews,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewOverviewCheckCountsDTO checks,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer resultsMarkedIncorrect,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewOverviewFeedbackCountsDTO feedback,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewBucketDTO> buckets,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewPracticeCountsDTO> practices) {
    public ReviewOverviewDTO {
        buckets = List.copyOf(buckets);
        practices = List.copyOf(practices);
    }
}
