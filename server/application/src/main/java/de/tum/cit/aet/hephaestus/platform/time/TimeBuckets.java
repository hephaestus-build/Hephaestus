package de.tum.cit.aet.hephaestus.platform.time;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;

/**
 * The time buckets of a range in a time zone, oldest first: every hour, day, week or month the range touches. The first
 * starts at or before the range; the last holds its final instant. The zone is resolved here, with Java's time zone
 * database, and the database only ever sees the instants the buckets start at.
 */
public record TimeBuckets(TimeRange range, TimeBucketSize size, List<Instant> starts) {

    static final int MAX_DAILY_DAYS = 31;
    static final int MAX_WEEKLY_DAYS = 184;

    public static TimeBuckets of(TimeRange range, ZoneId zone) {
        Duration length = Duration.between(range.from(), range.to());
        TimeBucketSize size = length.compareTo(Duration.ofDays(MAX_DAILY_DAYS)) <= 0
                ? TimeBucketSize.DAY
                : length.compareTo(Duration.ofDays(MAX_WEEKLY_DAYS)) <= 0 ? TimeBucketSize.WEEK : TimeBucketSize.MONTH;
        return of(range, zone, size);
    }

    public static TimeBuckets of(TimeRange range, ZoneId zone, TimeBucketSize size) {
        List<Instant> starts = new ArrayList<>();
        if (range.from().isBefore(range.to())) {
            var first = range.from().atZone(zone);
            var day = first.toLocalDate();
            var start = switch (size) {
                case HOUR -> first.truncatedTo(ChronoUnit.HOURS);
                case DAY -> day.atStartOfDay(zone);
                case WEEK ->
                    day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(zone);
                case MONTH -> day.withDayOfMonth(1).atStartOfDay(zone);
            };
            while (start.toInstant().isBefore(range.to())) {
                starts.add(start.toInstant());
                start = switch (size) {
                    case HOUR -> start.plusHours(1);
                    case DAY -> start.toLocalDate().plusDays(1).atStartOfDay(zone);
                    case WEEK -> start.toLocalDate().plusWeeks(1).atStartOfDay(zone);
                    case MONTH -> start.toLocalDate().plusMonths(1).atStartOfDay(zone);
                };
            }
        }
        return new TimeBuckets(range, size, List.copyOf(starts));
    }

    /**
     * The starts as seconds since the epoch, for {@code width_bucket(extract(epoch from ...), ...)}, which numbers
     * each instant by the last start at or before it, from 1. Comparing seconds keeps the time zone of the JVM and
     * of the database session out of it.
     */
    public Long[] epochSeconds() {
        return starts.stream().map(Instant::getEpochSecond).toArray(Long[]::new);
    }
}
