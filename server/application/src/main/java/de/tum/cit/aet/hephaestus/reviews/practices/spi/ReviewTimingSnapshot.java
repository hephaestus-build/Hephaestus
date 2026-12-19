package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Timing facts for one window. The sums are null if a retry replaced timestamps needed by that breakdown.
 *
 * @param differingShareReviews reviews in just one share set or with different part durations in the two sets
 * @param smallestMergeRemainder the smallest nonempty difference from a timing cohort that a merge cohort contains, or 0
 */
public record ReviewTimingSnapshot(
        Map<String, ReviewTimingStage> stages,
        @Nullable ReviewTimingSums total,
        @Nullable ReviewTimingSums finished,
        long differingShareReviews,
        long waitingLong,
        long finishedAfterMerge,
        long finishedAfterMergeStartedByMerge,
        long smallestMergeRemainder,
        long feedbackWithheldAsMerged,
        long feedbackWithheldAsMergedReviews) {
    public ReviewTimingSnapshot {
        stages = Map.copyOf(stages);
    }
}
