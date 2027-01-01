package de.tum.cit.aet.hephaestus.platform.runtime.time;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** A half-open time range, {@code [from, to)}. */
public record TimeRange(Instant from, Instant to) {

    /** This range widened to whole UTC days: {@code from} rounds down and {@code to} rounds up to a UTC midnight. */
    public TimeRange utcDays() {
        Instant end = to.truncatedTo(ChronoUnit.DAYS);
        return new TimeRange(from.truncatedTo(ChronoUnit.DAYS), end.equals(to) ? end : end.plus(1, ChronoUnit.DAYS));
    }
}
