package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Work in the same scope as the member timeline. Each change reviewed counts once in each bucket. */
public record ActivitySummaryDTO(
        Instant from, Instant to, ActivityCoverageDTO coverage, Count total, List<Count> weeks) {
    public record Count(
            @Nullable Instant start,
            long pullRequestsOpened,
            long pullRequestsMerged,
            long pullRequestsReviewed,
            long issuesOpened,
            long comments,
            ActivityBreakdownDTO breakdown) {}
}
