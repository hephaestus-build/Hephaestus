package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.time.TimeBucketSize;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(description = "Counts for one window, including all live results.")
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

        @Schema(description = "Review requests by kind of work, as listed in All reviews.")
        Map<String, Integer> workKinds,

        Map<String, Integer> failedReviews,
        Map<String, Integer> withheldFeedback,
        Map<String, Integer> failedFeedback) {
    public ReviewOverviewDTO {
        buckets = List.copyOf(buckets);
        practices = List.copyOf(practices);
        workKinds = Map.copyOf(workKinds);
    }
}
