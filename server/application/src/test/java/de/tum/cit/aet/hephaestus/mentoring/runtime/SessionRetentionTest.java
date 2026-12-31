package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CopyingSourceRetention;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SessionRetentionTest {
    @ParameterizedTest
    @CsvSource({
        "2026-12-30T12:00:00Z,2026-12-27T03:45:00Z",
        "2026-12-27T03:45:00Z,2026-12-27T03:45:00Z",
        "2026-12-27T03:44:59Z,2026-12-20T03:45:00Z"
    })
    void shouldKeepTheSameLimitsUntilTheNextWeekStarts(Instant now, Instant week) {
        assertThat(SessionRetention.week(now)).isEqualTo(week);
    }

    @Test
    void shouldEraseCopiesAtTheShortestSourceRetentionOfThisWorkspaceAndAfterThirtyDaysAtTheLatest() {
        CopyingSourceRetention slack = () -> Map.of(11L, Duration.ofDays(25), 12L, Duration.ofDays(20));
        CopyingSourceRetention longer = () -> Map.of(11L, Duration.ofDays(900));
        var retention = new SessionRetention(
                new FeedbackRetentionProperties(Duration.ofDays(400)),
                List.of(slack, longer),
                Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneOffset.UTC));
        assertThat(retention.answer(11)).isEqualTo(new JsonMapper().readTree("""
                {"messages":"2025-12-06T03:45:00Z","copies":"2026-12-16T03:45:00Z","next":"2027-01-03T03:45:00Z"}
                """));
        assertThat(retention.answer(13).required("copies").asString()).isEqualTo("2026-12-11T03:45:00Z");
    }

    @Test
    void shouldKeepAMessageForAtLeastADay() {
        assertThat(SessionRetention.dueAge(Duration.ofDays(14))).isEqualTo(Duration.ofDays(1));
        assertThat(SessionRetention.dueAge(Duration.ofDays(20))).isEqualTo(Duration.ofDays(6));
    }
}
