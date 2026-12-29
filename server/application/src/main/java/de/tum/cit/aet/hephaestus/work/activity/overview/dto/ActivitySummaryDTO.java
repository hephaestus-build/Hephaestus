package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Work in the same scope as the member timeline. Each change reviewed counts once in each bucket. */
public record ActivitySummaryDTO(
        @NonNull Instant from,
        @NonNull Instant to,
        @NonNull ActivityCoverageDTO coverage,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean comparisonAvailable,
        @NonNull ActivitySummaryCount total,
        @NonNull List<ActivitySummaryCount> weeks) {
    public record ActivitySummaryCount(
            @Nullable Instant start,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long pullRequestsOpened,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long pullRequestsMerged,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long pullRequestsReviewed,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long issuesOpened,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long comments,

            @NonNull ActivityBreakdownDTO breakdown) {}
}
