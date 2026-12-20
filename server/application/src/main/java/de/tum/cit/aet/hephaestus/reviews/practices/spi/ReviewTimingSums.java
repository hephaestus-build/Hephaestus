package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import org.jspecify.annotations.Nullable;

/**
 * The seconds each part took, over a set of reviews.
 *
 * @param fewestReviews the smallest nonempty cohort or remainder of the parts, or 0 where none holds time
 */
public record ReviewTimingSums(
        double asked,
        double queue,
        double preparation,
        double model,
        double runUnsplit,
        @Nullable Double posted,
        long fewestReviews) {}
