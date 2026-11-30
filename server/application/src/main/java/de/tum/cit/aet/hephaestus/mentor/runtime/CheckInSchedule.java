package de.tum.cit.aet.hephaestus.mentor.runtime;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

/**
 * A weekly check-in's schedule: a weekday and a local time in the person's zone. The next occurrence keeps the local
 * time across a daylight-saving change. A local time that does not exist that day moves to the next valid minute, the
 * end of the gap. A local time that occurs twice takes its first occurrence.
 */
public record CheckInSchedule(DayOfWeek weekday, LocalTime localTime, ZoneId timeZone) {
    public CheckInSchedule {
        localTime = localTime.withSecond(0).withNano(0);
    }

    /** The first occurrence strictly after {@code now}. */
    public Instant nextAfter(Instant now) {
        LocalDate today = LocalDate.ofInstant(now, timeZone);
        LocalDate day = today.with(TemporalAdjusters.nextOrSame(weekday));
        Instant next = at(day);
        return next.isAfter(now) ? next : at(day.plusWeeks(1));
    }

    private Instant at(LocalDate day) {
        LocalDateTime local = day.atTime(localTime);
        var rules = timeZone.getRules();
        if (rules.getValidOffsets(local).isEmpty()) {
            return rules.getTransition(local).getInstant();
        }
        return local.atZone(timeZone).toInstant();
    }
}
