package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import org.jspecify.annotations.Nullable;

/**
 * One stage's measurements as they are. The reader decides what to show.
 *
 * @param count the measurements, of which one review can give more than one
 * @param reviews the distinct reviews measured
 * @param smallestRemainder the smallest nonempty difference from a timing cohort this stage contains, or 0
 */
public record ReviewTimingStage(
        long count,
        long reviews,
        long smallestRemainder,
        @Nullable Double medianSeconds,
        @Nullable Double p90Seconds) {}
