package de.tum.cit.aet.hephaestus.connections.connection;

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

    private static final String WAITING = ConnectionMetricNames.CONNECTION_PROBLEMS;
    private static final String OPEN = ConnectionMetricNames.INTEGRATION_PROVIDER_RESOURCE_CLEANUP_OPEN;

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

        // A credential is refused now, but no read can show it.
        stored = 1;
        unavailable = true;
        clock.advance(Duration.ofMinutes(20));
        gauges.sample();
        assertThat(value(WAITING)).isZero();
        assertThat(readAt("integration_connection_problems")).isEqualTo(start);

        unavailable = false;
        gauges.sample();
        assertThat(value(WAITING)).isEqualTo(1);
        assertThat(readAt("integration_connection_problems"))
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
        assertThat(readAt("integration_connection_problems")).isEqualTo(start);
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
        assertThat(readAt("integration_provider_resource_cleanup_open")).isEqualTo(start + 30);
        assertThat(readAt("integration_connection_problems")).isEqualTo(start);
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
        return (long) meters.get(ConnectionMetricNames.INTEGRATION_GAUGE_READ_TIMESTAMP)
                .tag("gauge", gauge)
                .gauge()
                .value();
    }
}
