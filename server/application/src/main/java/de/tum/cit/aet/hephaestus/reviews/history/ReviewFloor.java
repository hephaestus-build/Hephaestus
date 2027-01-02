package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.platform.privacy.counts.SmallCounts;
import org.jspecify.annotations.Nullable;

/**
 * The minimum number of reviews behind a historical figure (ADR 0125 decision 14). A shown group can include zero.
 * The service also decides whether to withhold the group and whether to withhold a total because of its parts.
 */
final class ReviewFloor {

    private ReviewFloor() {}

    /** Whether the figures of this many reviews are withheld: from 1 to {@link SmallCounts#MINIMUM} - 1. */
    static boolean withholds(long reviews) {
        return reviews > 0 && !SmallCounts.enough(reviews);
    }

    /** A figure of a shown cell: null when the figure itself is read from too few reviews. */
    static @Nullable Integer shown(int figure, long reviews) {
        return withholds(reviews) ? null : figure;
    }
}
