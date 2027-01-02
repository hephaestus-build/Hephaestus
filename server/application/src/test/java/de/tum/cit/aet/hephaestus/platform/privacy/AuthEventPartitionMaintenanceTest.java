package de.tum.cit.aet.hephaestus.platform.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class AuthEventPartitionMaintenanceTest extends BaseUnitTest {

    @Mock
    private AuthEventRepository repository;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    void shouldCountASuccessWhenTheMaintenanceCompletes() {
        when(repository.maintainPartitions()).thenReturn(1);

        new AuthEventPartitionMaintenance(repository, new PrivacyJobMetrics(registry)).maintain();

        assertThat(runs("success")).isEqualTo(1);
        assertThat(runs("failure")).isZero();
    }

    @Test
    void shouldCountAFailureAndRethrowWhenTheMaintenanceFails() {
        when(repository.maintainPartitions()).thenThrow(new IllegalStateException("skipped"));
        var maintenance = new AuthEventPartitionMaintenance(repository, new PrivacyJobMetrics(registry));

        assertThatThrownBy(maintenance::maintain).isInstanceOf(IllegalStateException.class);

        assertThat(runs("failure")).isEqualTo(1);
        assertThat(runs("success")).isZero();
    }

    private double runs(String outcome) {
        return registry.get("privacy.job.completed")
                .tags("job", "auth_event_retention", "outcome", outcome)
                .counter()
                .count();
    }
}
