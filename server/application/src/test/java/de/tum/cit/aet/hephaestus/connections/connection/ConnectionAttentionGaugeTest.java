package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.AttentionCount;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;

class ConnectionAttentionGaugeTest extends BaseUnitTest {

    @Mock
    private ConnectionRepository connections;

    @Test
    @DisplayName("a failed read keeps the last count, and no count is known before the first read")
    void shouldKeepTheLastCountWhenAReadFails() {
        MeterRegistry meters = new SimpleMeterRegistry();
        MutableClock clock = MutableClock.atFixedInstant();
        new ConnectionAttentionGauge(connections, meters, clock);
        when(connections.countAttentionByKindAndProblem())
                .thenThrow(new DataAccessResourceFailureException("synthetic"))
                .thenReturn(List.of(new AttentionCount(IntegrationKind.GITLAB, Problem.CREDENTIAL_REVOKED, 2)))
                .thenThrow(new DataAccessResourceFailureException("synthetic"))
                .thenReturn(List.of());

        assertThat(refused(meters)).isNaN();
        clock.advance(Duration.ofSeconds(11));
        assertThat(refused(meters)).isEqualTo(2);
        clock.advance(Duration.ofSeconds(11));
        assertThat(refused(meters)).isEqualTo(2);
        clock.advance(Duration.ofSeconds(11));
        assertThat(refused(meters)).isZero();
    }

    @Test
    @DisplayName("one failed read serves every series of a scrape")
    void shouldReadOnceForEachScrapeWhenTheReadFails() {
        MeterRegistry meters = new SimpleMeterRegistry();
        new ConnectionAttentionGauge(connections, meters, MutableClock.atFixedInstant());
        when(connections.countAttentionByKindAndProblem())
                .thenThrow(new DataAccessResourceFailureException("synthetic"));

        assertThat(meters.get(ConnectionMetrics.CONNECTION_ATTENTION).gauges())
                .hasSizeGreaterThan(1)
                .allSatisfy(series -> assertThat(series.value()).isNaN());

        verify(connections).countAttentionByKindAndProblem();
    }

    private static double refused(MeterRegistry meters) {
        return meters.get(ConnectionMetrics.CONNECTION_ATTENTION)
                .tags("kind", "gitlab", "problem", "credential_revoked")
                .gauge()
                .value();
    }
}
