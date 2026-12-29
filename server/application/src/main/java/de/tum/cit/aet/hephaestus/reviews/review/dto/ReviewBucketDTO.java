package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(description = "One UTC hour, day, week or month of workspace activity.")
public record ReviewBucketDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant start,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer reviews,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer results,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer feedback,

        @Nullable Breakdown breakdown) {
    @Schema(
            name = "ReviewBucketBreakdownDTO",
            description = "Nonzero counts for the same workspace, dates and reader as the period totals.")
    public record Breakdown(
            Map<String, Integer> reviews,
            Map<String, Integer> workKinds,
            Map<String, Integer> results,

            @Schema(description = "Nonzero result counts by practice slug and outcome, recorded in this interval.")
            Map<String, Map<String, Integer>> resultsByPractice,

            Map<String, Integer> feedback) {}
}
