package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Crossing the 90th percentile alone is routine. A stage alert needs both a relative and an absolute delay. */
public final class ReviewStageDelay {
    private ReviewStageDelay() {}

    /** The usual time is the 90th percentile in seconds for this stage. */
    public static boolean delayed(Instant now, @Nullable Instant oldest, @Nullable Double usual) {
        if (oldest == null || usual == null) return false;
        double seconds = Math.max(2 * usual, usual + 600);
        return !oldest.isAfter(now.minusNanos(Math.round(seconds * 1_000_000_000)));
    }
}
