package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationRepository.OpenCount;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter.Removal;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;

class ProviderResourceCleanupMetricsTest extends BaseUnitTest {

    @Mock
    private ProviderResourceOperationRepository operations;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final StoredGauges gauges = new StoredGauges(meters, Clock.systemUTC(), GaugeFixtures.organizations());
    private ProviderResourceCleanupMetrics metrics;

    private record Count(IntegrationKind getKind, ProviderResourceOperationState getState, long getAmount)
            implements OpenCount {}

    @BeforeEach
    void createMetrics() {
        metrics = new ProviderResourceCleanupMetrics(operations, gauges, meters, TestTool.tools());
    }

    @Test
    void shouldKeepTheOpenCountOfEachKindAndStateWhenAReadFails() {
        when(operations.countOpenByKindAndState())
                .thenReturn(List.of(
                        new Count(IntegrationKind.GITLAB, ProviderResourceOperationState.PENDING, 2),
                        new Count(IntegrationKind.SLACK, ProviderResourceOperationState.PENDING, 1)))
                .thenThrow(new DataAccessResourceFailureException("synthetic"));

        gauges.sample();
        gauges.sample();

        assertThat(open("gitlab", "pending")).isEqualTo(2);
        assertThat(open("slack", "pending")).isEqualTo(1);
        assertThat(open("gitlab", "checking")).isZero();
    }

    /** An alert reads the increase of these counters, so each one must exist before its first count. */
    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldExportEveryOutcomeAsZeroBeforeTheFirstAttempt(IntegrationKind kind) {
        assertThat(attempts(kind, "internal_error")).isZero();
        assertThat(attempts(kind, "discovery_unconfirmed")).isZero();
        assertThat(attempts(kind, "terminal_success")).isZero();
        assertThat(attempts(kind, "needs_authorization")).isZero();
    }

    @Test
    void shouldCountOnTheSeriesThatExistsSinceTheStart() {
        int atStart = meters.getMeters().size();

        for (Removal outcome : Removal.values()) metrics.ended(IntegrationKind.GITLAB, outcome);
        metrics.discoveryUnconfirmed(IntegrationKind.GITLAB);
        metrics.failed(IntegrationKind.GITLAB);

        assertThat(meters.getMeters()).hasSize(atStart);
        assertThat(attempts(IntegrationKind.GITLAB, "internal_error")).isEqualTo(1);
        assertThat(attempts(IntegrationKind.GITLAB, "needs_authorization")).isEqualTo(1);
        assertThat(attempts(IntegrationKind.SLACK, "internal_error")).isZero();
    }

    private double open(String kind, String state) {
        return meters.get(ProviderResourceCleanupMetricNames.OPEN)
                .tags("kind", kind, "state", state)
                .gauge()
                .value();
    }

    /** Fails if the counter does not exist. */
    private double attempts(IntegrationKind kind, String outcome) {
        return meters.get(ProviderResourceCleanupMetricNames.ATTEMPTS)
                .tags("kind", kind.path(), "outcome", outcome)
                .counter()
                .count();
    }
}
