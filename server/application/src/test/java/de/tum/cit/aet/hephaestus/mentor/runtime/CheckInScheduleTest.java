package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class CheckInScheduleTest {
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void shouldTakeTodayWhenTheTimeIsStillAhead() {
        var schedule = new CheckInSchedule(DayOfWeek.MONDAY, LocalTime.of(9, 0), BERLIN);

        assertThat(schedule.nextAfter(Instant.parse("2026-11-30T07:00:00Z")))
                .isEqualTo(Instant.parse("2026-11-30T08:00:00Z"));
    }

    @Test
    void shouldTakeNextWeekWhenTheTimeIsNowOrPast() {
        var schedule = new CheckInSchedule(DayOfWeek.MONDAY, LocalTime.of(9, 0), BERLIN);

        assertThat(schedule.nextAfter(Instant.parse("2026-11-30T08:00:00Z")))
                .isEqualTo(Instant.parse("2026-12-07T08:00:00Z"));
        assertThat(schedule.nextAfter(Instant.parse("2026-11-30T08:00:01Z")))
                .isEqualTo(Instant.parse("2026-12-07T08:00:00Z"));
    }

    @Test
    void shouldTakeTheNextMatchingWeekdayInThePersonsZone() {
        // Sunday 23:30 UTC is already Monday in Tokyo.
        var schedule = new CheckInSchedule(DayOfWeek.MONDAY, LocalTime.of(9, 0), ZoneId.of("Asia/Tokyo"));

        assertThat(schedule.nextAfter(Instant.parse("2026-11-29T23:30:00Z")))
                .isEqualTo(Instant.parse("2026-11-30T00:00:00Z"));
    }

    @Test
    void shouldKeepTheLocalTimeAcrossTheSpringChange() {
        var schedule = new CheckInSchedule(DayOfWeek.MONDAY, LocalTime.of(9, 0), BERLIN);

        assertThat(schedule.nextAfter(Instant.parse("2027-03-22T09:00:00Z")))
                .as("09:00 summer time, the week after the change")
                .isEqualTo(Instant.parse("2027-03-29T07:00:00Z"));
    }

    @Test
    void shouldKeepTheLocalTimeAcrossTheAutumnChange() {
        var schedule = new CheckInSchedule(DayOfWeek.MONDAY, LocalTime.of(9, 0), BERLIN);

        assertThat(schedule.nextAfter(Instant.parse("2026-10-19T08:00:00Z")))
                .as("09:00 winter time, the week after the change")
                .isEqualTo(Instant.parse("2026-10-26T08:00:00Z"));
    }

    @Test
    void shouldMoveATimeInTheSpringGapToTheNextValidMinute() {
        // On 2027-03-28 Berlin skips from 02:00 to 03:00 local time.
        var schedule = new CheckInSchedule(DayOfWeek.SUNDAY, LocalTime.of(2, 30), BERLIN);

        assertThat(schedule.nextAfter(Instant.parse("2027-03-27T12:00:00Z")))
                .as("03:00 summer time")
                .isEqualTo(Instant.parse("2027-03-28T01:00:00Z"));
        assertThat(schedule.nextAfter(Instant.parse("2027-03-28T12:00:00Z")))
                .as("02:30 again the week after")
                .isEqualTo(Instant.parse("2027-04-04T00:30:00Z"));
    }

    @Test
    void shouldTakeTheFirstOccurrenceOfATimeInTheAutumnOverlap() {
        // On 2026-10-25 Berlin repeats 02:00 to 03:00 local time.
        var schedule = new CheckInSchedule(DayOfWeek.SUNDAY, LocalTime.of(2, 30), BERLIN);

        assertThat(schedule.nextAfter(Instant.parse("2026-10-24T12:00:00Z")))
                .as("02:30 summer time")
                .isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
        assertThat(schedule.nextAfter(Instant.parse("2026-10-25T00:30:00Z")))
                .as("not the second 02:30 of the same day")
                .isEqualTo(Instant.parse("2026-11-01T01:30:00Z"));
    }
}
