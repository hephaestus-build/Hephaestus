package de.tum.cit.aet.hephaestus.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class TimeWindowTest extends BaseUnitTest {
    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void shouldAcceptOpenAndEqualBoundsWhenAFilterReadsAWindow() {
        assertThatCode(() -> new TimeWindow(null, null)).doesNotThrowAnyException();
        assertThatCode(() -> new TimeWindow(START, null)).doesNotThrowAnyException();
        assertThatCode(() -> new TimeWindow(null, START)).doesNotThrowAnyException();
        assertThatCode(() -> new TimeWindow(START, START)).doesNotThrowAnyException();
    }

    @Test
    void shouldAnswerBadRequestWhenTheWindowRunsBackwards() {
        assertThatThrownBy(() -> new TimeWindow(START.plusMillis(1), START))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
