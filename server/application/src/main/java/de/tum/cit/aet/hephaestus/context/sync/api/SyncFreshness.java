package de.tum.cit.aet.hephaestus.context.sync.api;

import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** How old the last sync of something is, measured against the schedule of its connection. */
public enum SyncFreshness {
    NEVER,
    /** The schedule has no regular interval, so nothing says whether the last sync is old. */
    UNKNOWN,
    FRESH,
    STALE,
    VERY_STALE;

    /** Between two runs everything is up to one interval old. Only after two intervals has it missed a run. */
    private static final int STALE_INTERVALS = 2;

    private static final int VERY_STALE_INTERVALS = 6;

    static SyncFreshness of(@Nullable Instant lastSyncedAt, @Nullable Duration interval, Instant now) {
        if (lastSyncedAt == null) return NEVER;
        if (interval == null || !interval.isPositive()) return UNKNOWN;
        if (lastSyncedAt.isBefore(now.minus(interval.multipliedBy(VERY_STALE_INTERVALS)))) return VERY_STALE;
        return lastSyncedAt.isBefore(now.minus(interval.multipliedBy(STALE_INTERVALS))) ? STALE : FRESH;
    }

    boolean missedARun() {
        return this == STALE || this == VERY_STALE;
    }
}
