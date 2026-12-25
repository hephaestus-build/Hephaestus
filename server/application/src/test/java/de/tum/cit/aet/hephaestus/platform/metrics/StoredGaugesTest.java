package de.tum.cit.aet.hephaestus.platform.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class StoredGaugesTest extends BaseUnitTest {

    private static final String WAITING = CoreMetrics.ACTION_BACKLOG;
    private static final String OPEN = CoreMetrics.PERSON_DATA_ERASURE_WAITING;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MutableClock clock = MutableClock.atFixedInstant();
    private final StoredGauges gauges = new StoredGauges(meters, clock);

    private int stored;
    private boolean unavailable;

    @Test
    void shouldKeepTheLastValueAndShowItsAgeWhenLaterReadsFail() {
        long start = clock.instant().getEpochSecond();
        gauge(WAITING, this::read);
        gauges.sample();
        assertThat(value(WAITING)).isZero();

        // One row waits now, but no read can show it.
        stored = 1;
        unavailable = true;
        clock.advance(Duration.ofMinutes(20));
        gauges.sample();
        assertThat(value(WAITING)).isZero();
        assertThat(readAt("action_backlog")).isEqualTo(start);

        unavailable = false;
        gauges.sample();
        assertThat(value(WAITING)).isEqualTo(1);
        assertThat(readAt("action_backlog"))
                .isEqualTo(start + Duration.ofMinutes(20).toSeconds());
    }

    @Test
    void shouldHaveNoValueAndTheAgeOfTheServerWhenNoReadEverSucceeded() {
        long start = clock.instant().getEpochSecond();
        gauge(WAITING, this::read);
        unavailable = true;
        clock.advance(Duration.ofMinutes(20));
        gauges.sample();

        assertThat(value(WAITING)).isNaN();
        assertThat(readAt("action_backlog")).isEqualTo(start);
    }

    @Test
    void shouldReadTheOtherGaugesWhenOneReadFails() {
        long start = clock.instant().getEpochSecond();
        gauge(WAITING, this::read);
        gauge(OPEN, () -> 3);
        unavailable = true;
        clock.advance(Duration.ofSeconds(30));
        gauges.sample();

        assertThat(value(OPEN)).isEqualTo(3);
        assertThat(readAt("person_data_erasure_waiting")).isEqualTo(start + 30);
        assertThat(readAt("action_backlog")).isEqualTo(start);
    }

    private int read() {
        if (unavailable) throw new DataAccessResourceFailureException("synthetic");
        return stored;
    }

    private void gauge(String name, Supplier<Integer> query) {
        gauges.read(name, query).gauge(name, "synthetic", Tags.empty(), Integer::doubleValue);
    }

    private double value(String name) {
        return meters.get(name).gauge().value();
    }

    private long readAt(String gauge) {
        return (long) meters.get(CoreMetrics.INTEGRATION_GAUGE_READ_TIMESTAMP)
                .tag("gauge", gauge)
                .gauge()
                .value();
    }
}
