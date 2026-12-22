package de.tum.cit.aet.hephaestus.connections.cleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Removal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** An alert reads the increase of these counters, so each one must exist before its first count. */
class ProviderResourceCleanupMetricsTest extends BaseUnitTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ProviderResourceCleanupMetrics metrics =
            new ProviderResourceCleanupMetrics(mock(ProviderResourceOperationRepository.class), meters);

    @ParameterizedTest
    @EnumSource(IntegrationKind.class)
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

    /** Fails if the counter does not exist. */
    private double attempts(IntegrationKind kind, String outcome) {
        return meters.get(ConnectionMetricNames.INTEGRATION_PROVIDER_RESOURCE_CLEANUP_ATTEMPTS)
                .tags("kind", kind.path(), "outcome", outcome)
                .counter()
                .count();
    }
}
