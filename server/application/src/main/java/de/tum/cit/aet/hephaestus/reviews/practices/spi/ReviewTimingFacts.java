package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.Set;
import java.util.UUID;

/**
 * What the product knows about the reviews of a timing window, as it is.
 *
 * @param askedReviews the reviews that {@code asked} holds time of
 * @param finishedAskedReviews the reviews that {@code finishedAsked} holds time of
 * @param feedbackWithheldAsMergedReviews the distinct reviews of the feedback withheld as merged
 */
public record ReviewTimingFacts(
        double asked,
        Set<UUID> askedReviews,
        double finishedAsked,
        Set<UUID> finishedAskedReviews,
        Set<UUID> finishedAfterMerge,
        Set<UUID> finishedAfterMergeStartedByMerge,
        long feedbackWithheldAsMerged,
        long feedbackWithheldAsMergedReviews) {
    public ReviewTimingFacts {
        askedReviews = Set.copyOf(askedReviews);
        finishedAskedReviews = Set.copyOf(finishedAskedReviews);
        finishedAfterMerge = Set.copyOf(finishedAfterMerge);
        finishedAfterMergeStartedByMerge = Set.copyOf(finishedAfterMergeStartedByMerge);
    }
}
