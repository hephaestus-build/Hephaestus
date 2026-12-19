package de.tum.cit.aet.hephaestus.mentor.practices.weeklydigest;

import de.tum.cit.aet.hephaestus.reviews.practices.profile.OverviewWindow;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * One local calendar week of a developer: after Monday 00:00, at or before the next Monday 00:00, in their time zone.
 * A weekly digest that was written before the digest was retired stores its week in this form.
 *
 * @param weekStart the Monday the week starts on
 */
public record WeeklyDigestWindow(LocalDate weekStart, ZoneId zone) {

    public WeeklyDigestWindow {
        if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new IllegalArgumentException("A weekly digest week starts on a Monday, not " + weekStart);
        }
    }

    public Instant start() {
        return weekStart.atStartOfDay(zone).toInstant();
    }

    public Instant end() {
        return weekStart.plusWeeks(1).atStartOfDay(zone).toInstant();
    }

    /** The same span as the Practice profile reads change over, so "in the window" means one thing. */
    public OverviewWindow overview() {
        return new OverviewWindow(start(), end());
    }
}
