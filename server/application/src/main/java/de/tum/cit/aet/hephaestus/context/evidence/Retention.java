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
 * @param traceDays days that the trace of a Review or a turn stays after its end, 7 to 180
 */
@ConfigurationProperties(prefix = "hephaestus.retention")
public record Retention(
        @DefaultValue("24") int historyMonths,
        @DefaultValue("90") int traceDays) {
    public Retention {
        if (historyMonths < 6 || historyMonths > 60)
            throw new IllegalArgumentException("History must be 6 to 60 months");
        if (traceDays < 7 || traceDays > 180) throw new IllegalArgumentException("Trace must be 7 to 180 days");
    }

    public Instant historyCutoff(Instant now) {
        return now.atZone(ZoneOffset.UTC).minusMonths(historyMonths).toInstant();
    }

    public Instant historyEnd(Instant lastActivity) {
        return lastActivity.atZone(ZoneOffset.UTC).plusMonths(historyMonths).toInstant();
    }

    public Instant traceCutoff(Instant now) {
        return now.minus(traceDays, ChronoUnit.DAYS);
    }
}
