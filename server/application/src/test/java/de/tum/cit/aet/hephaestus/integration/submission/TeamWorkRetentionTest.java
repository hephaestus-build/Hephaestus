package de.tum.cit.aet.hephaestus.integration.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** When a course's team work ends, and which keep periods the instance accepts. */
@Tag("unit")
class TeamWorkRetentionTest {

    @Test
    void shouldKeepWorkUntilTheStartOfTheDayAfterTheCourseEndPlusTheKeepPeriodInUtc() {
        assertThat(TeamWorkRetentionService.keepUntil(LocalDate.of(2027, 2, 12), Period.ofMonths(6)))
                .isEqualTo(Instant.parse("2027-08-13T00:00:00Z"));
    }

    @Test
    void shouldKeepWorkUntilTheEndOfTheCourseEndDayWhenTheKeepPeriodIsZero() {
        assertThat(TeamWorkRetentionService.keepUntil(LocalDate.of(2026, 12, 14), Period.ZERO))
                .isEqualTo(Instant.parse("2026-12-15T00:00:00Z"));
    }

    @Test
    void shouldAcceptTenYearsAndRefuseALongerPeriod() {
        assertThat(new TeamWorkRetentionProperties(Period.ofYears(10)).keepAfterCourseEnd())
                .isEqualTo(Period.ofYears(10));
        for (Period tooLong : List.of(Period.of(10, 1, 0), Period.ofDays(3661), Period.ofYears(999_999_999))) {
            assertThatThrownBy(() -> new TeamWorkRetentionProperties(tooLong))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("at most 10 years");
        }
    }

    @Test
    void shouldKeepSixMonthsByDefaultAndRefuseANegativePeriod() {
        assertThat(new TeamWorkRetentionProperties(Period.parse("P6M")).keepAfterCourseEnd())
                .isEqualTo(Period.ofMonths(6));
        assertThatThrownBy(() -> new TeamWorkRetentionProperties(Period.ofDays(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be negative");
    }
}
