package de.tum.cit.aet.hephaestus.work.integration.submission;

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
    void shouldKeepWorkUntilTheStartOfTheDayAfterTheDefaultProjectEndPlusTheKeepPeriodInUtc() {
        assertThat(TeamWorkRetentionService.keepUntil(LocalDate.of(2027, 2, 12), Period.ofMonths(6)))
                .isEqualTo(Instant.parse("2027-08-13T00:00:00Z"));
    }

    @Test
    void shouldKeepWorkUntilTheEndOfTheDefaultProjectEndDayWhenTheKeepPeriodIsZero() {
        assertThat(TeamWorkRetentionService.keepUntil(LocalDate.of(2026, 12, 14), Period.ZERO))
                .isEqualTo(Instant.parse("2026-12-15T00:00:00Z"));
    }

    @Test
    void shouldAcceptOneUnitUpToTenYearsAndRefuseTheRest() {
        for (String ok : List.of("P0D", "P6M", "P10Y", "P120M", "P3660D", "P2W")) {
            assertThat(new TeamWorkRetentionProperties(Period.parse(ok)).keepAfterProjectEnd())
                    .isEqualTo(Period.parse(ok));
        }
        for (String refused : List.of("P10Y1D", "P1Y6M", "P11Y", "P121M", "P3661D", "P999999999Y")) {
            assertThatThrownBy(() -> new TeamWorkRetentionProperties(Period.parse(refused)))
                    .as(refused)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("at most 10 years");
        }
    }

    @Test
    void shouldKeepSixMonthsByDefaultAndRefuseANegativePeriod() {
        assertThat(new TeamWorkRetentionProperties(Period.parse("P6M")).keepAfterProjectEnd())
                .isEqualTo(Period.ofMonths(6));
        assertThatThrownBy(() -> new TeamWorkRetentionProperties(Period.ofDays(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be negative");
    }
}
