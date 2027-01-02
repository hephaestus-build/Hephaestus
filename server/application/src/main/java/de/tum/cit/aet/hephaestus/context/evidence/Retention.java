package de.tum.cit.aet.hephaestus.context.evidence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * History starts at the last activity. Trace retention starts when the Review or turn ends.
 *
 * @param historyMonths months that history stays after its last activity, 6 to 60
 */
@ConfigurationProperties(prefix = "hephaestus.retention")
public record Retention(@DefaultValue("24") int historyMonths) {
    /** The trace of a Review or a turn is a technical record. */
    private static final int TRACE_DAYS = 30;

    public Retention {
        if (historyMonths < 6 || historyMonths > 60)
            throw new IllegalArgumentException("History must be 6 to 60 months");
    }

    public Instant historyCutoff(Instant now) {
        return now.atZone(ZoneOffset.UTC).minusMonths(historyMonths).toInstant();
    }

    public Instant historyEnd(Instant lastActivity) {
        return lastActivity.atZone(ZoneOffset.UTC).plusMonths(historyMonths).toInstant();
    }

    public Instant traceCutoff(Instant now) {
        return now.minus(TRACE_DAYS, ChronoUnit.DAYS);
    }
}
