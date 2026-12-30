package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.spi.EndedRunInputs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class AgentSandboxConfigurationTest extends BaseUnitTest {
    @Test
    void shouldReleaseEndedInputsOnTheLeaseIntervalWithoutDispatch() {
        var capacity = mock(AgentCapacityProperties.class);
        when(capacity.leaseRenewal()).thenReturn(Duration.ofSeconds(25));
        var inputs = mock(EndedRunInputs.class);

        var tasks = new AgentSandboxConfiguration()
                .endedRunInputCleanup(inputs, capacity)
                .getFixedDelayTaskList();

        assertThat(tasks).singleElement().satisfies(task -> {
            assertThat(task.getIntervalDuration()).isEqualTo(capacity.leaseRenewal());
            task.getRunnable().run();
        });
        verify(inputs).releaseEnded();
    }
}
