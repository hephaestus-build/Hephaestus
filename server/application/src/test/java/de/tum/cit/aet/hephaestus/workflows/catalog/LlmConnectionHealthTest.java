package de.tum.cit.aet.hephaestus.workflows.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageFundingSource;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Objects;
import org.junit.jupiter.api.Test;

class LlmConnectionHealthTest extends BaseUnitTest {

    private static final long CONNECTION = 7L;

    private final LlmConnectionHealth health =
            new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults(), Duration.ofMillis(200));

    @Test
    void shouldPublishTheStateOfAModelBreakerCreatedAfterStartup() {
        var meters = new SimpleMeterRegistry();
        var registry = new LlmCircuitBreakerConfiguration().circuitBreakerRegistry(meters);
        assertThat(registry.getAllCircuitBreakers()).isEmpty();
        var models = new LlmConnectionHealth(registry);
        Objects.requireNonNull(models.acquire(UsageFundingSource.INSTANCE, CONNECTION))
                .succeeded();
        assertThat(meters.get("resilience4j.circuitbreaker.state")
                        .tags("name", "llm-connection-INSTANCE-7", "state", "closed")
                        .gauge()
                        .value())
                .isOne();
    }

    private void fail(long connection) {
        Objects.requireNonNull(health.acquire(UsageFundingSource.INSTANCE, connection))
                .failed(new IllegalStateException("upstream stalled"));
    }

    @Test
    void shouldRefuseCallsOnlyOnTheConnectionThatFailedRepeatedly() {
        fail(CONNECTION);
        fail(CONNECTION);
        assertThat(health.isOpen(UsageFundingSource.INSTANCE, CONNECTION)).isFalse();

        fail(CONNECTION);

        assertThat(health.isOpen(UsageFundingSource.INSTANCE, CONNECTION)).isTrue();
        assertThat(health.acquire(UsageFundingSource.INSTANCE, CONNECTION)).isNull();
        assertThat(health.acquire(UsageFundingSource.INSTANCE, CONNECTION + 1)).isNotNull();
        assertThat(health.acquire(UsageFundingSource.WORKSPACE, CONNECTION)).isNotNull();
    }

    @Test
    void shouldLetOneCallProbeTheProviderAfterTheCooldownAndCloseWhenItAnswers() {
        fail(CONNECTION);
        fail(CONNECTION);
        fail(CONNECTION);

        await().atMost(Duration.ofSeconds(5)).until(() -> !health.isOpen(UsageFundingSource.INSTANCE, CONNECTION));
        LlmConnectionHealth.Permit probe = health.acquire(UsageFundingSource.INSTANCE, CONNECTION);
        assertThat(probe).as("the probe").isNotNull();
        assertThat(health.acquire(UsageFundingSource.INSTANCE, CONNECTION))
                .as("a second call while the probe runs")
                .isNull();
        Objects.requireNonNull(probe).succeeded();

        assertThat(health.acquire(UsageFundingSource.INSTANCE, CONNECTION)).isNotNull();
    }

    @Test
    void shouldNotCountACallThatSaysNothingAboutTheProvider() {
        for (int call = 0; call < 5; call++) {
            Objects.requireNonNull(health.acquire(UsageFundingSource.INSTANCE, CONNECTION))
                    .released();
        }
        fail(CONNECTION);
        fail(CONNECTION);

        assertThat(health.isOpen(UsageFundingSource.INSTANCE, CONNECTION)).isFalse();
    }
}
