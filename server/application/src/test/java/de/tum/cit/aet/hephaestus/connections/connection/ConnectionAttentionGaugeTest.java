package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.WaitingConnection;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.sync.MutableClock;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;

class ConnectionAttentionGaugeTest extends BaseUnitTest {

    private static final long SUSPENDED = 3L;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ActiveWorkspaceIds workspaces;

    @Test
    @DisplayName("a failed read keeps the last count, and no count is known before the first read")
    void shouldKeepTheLastCountWhenAReadFails() {
        MeterRegistry meters = new SimpleMeterRegistry();
        MutableClock clock = MutableClock.atFixedInstant();
        new ConnectionAttentionGauge(connections, workspaces, meters, clock);
        when(workspaces.activeWorkspaceIds()).thenReturn(List.of(1L, 2L));
        when(connections.findActiveWithProblem())
                .thenThrow(new DataAccessResourceFailureException("synthetic"))
                .thenReturn(List.of(refused(1L), refused(2L), refused(SUSPENDED)))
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
        new ConnectionAttentionGauge(connections, workspaces, meters, MutableClock.atFixedInstant());
        when(connections.findActiveWithProblem()).thenThrow(new DataAccessResourceFailureException("synthetic"));

        assertThat(meters.get(ConnectionMetrics.CONNECTION_ATTENTION).gauges())
                .hasSizeGreaterThan(1)
                .allSatisfy(series -> assertThat(series.value()).isNaN());

        verify(connections).findActiveWithProblem();
    }

    private static WaitingConnection refused(long workspaceId) {
        return new WaitingConnection(workspaceId, IntegrationKind.GITLAB, Problem.CREDENTIAL_REVOKED);
    }

    private static double refused(MeterRegistry meters) {
        return meters.get(ConnectionMetrics.CONNECTION_ATTENTION)
                .tags("kind", "gitlab", "problem", "credential_revoked")
                .gauge()
                .value();
    }
}
