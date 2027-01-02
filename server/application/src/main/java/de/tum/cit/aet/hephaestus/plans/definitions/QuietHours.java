package de.tum.cit.aet.hephaestus.plans.definitions;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.jspecify.annotations.Nullable;

/** The hours in which Hephaestus does not write first. The start belongs to them, the end does not. */
record QuietHours(LocalTime start, LocalTime end, ZoneId timeZone) {

    static QuietHours usual(ZoneId timeZone) {
        return new QuietHours(LocalTime.of(22, 0), LocalTime.of(8, 0), timeZone);
    }

    /** When the quiet hours around this time end, or null outside them. Equal hours switch them off. */
    @Nullable
    Instant endAfter(Instant now) {
        LocalDate today = now.atZone(timeZone).toLocalDate();
        Instant fromToday = endOfThoseFrom(today, now);
        return fromToday == null && end.isBefore(start) ? endOfThoseFrom(today.minusDays(1), now) : fromToday;
    }

    /** Compares points in time, not local times: when the clocks go back, one local time comes twice. */
    @Nullable
    private Instant endOfThoseFrom(LocalDate day, Instant now) {
        LocalDate lastDay = end.isBefore(start) ? day.plusDays(1) : day;
        Instant startsAt = day.atTime(start).atZone(timeZone).toInstant();
        Instant endsAt = lastDay.atTime(end).atZone(timeZone).toInstant();
        return now.isBefore(startsAt) || !now.isBefore(endsAt) ? null : endsAt;
    }
}
