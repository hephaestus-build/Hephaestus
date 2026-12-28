package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.spi.TimeBucketSize;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(
        description = "Counts for one window. 0 is shown when its group is shown."
                + " Every count in a withheld group is null, including 0. Queued and running counts are exact."
                + " Results leave out personal reviews.")
public record ReviewOverviewDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant from,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant to,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) TimeBucketSize bucket,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStatusCountsDTO reviews,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewOverviewResultCountsDTO results,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer resultsMarkedIncorrect,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewOverviewFeedbackCountsDTO feedback,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewBucketDTO> buckets,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewPracticeCountsDTO> practices,

        @Schema(description = "Review requests by kind of work. Empty if any part is withheld.")
        Map<String, Integer> workKinds) {
    public ReviewOverviewDTO {
        buckets = List.copyOf(buckets);
        practices = List.copyOf(practices);
        workKinds = Map.copyOf(workKinds);
    }
}
