package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.metrics.WorkspaceMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OwnerlessWorkspaceMeterTest extends BaseUnitTest {

    @Mock
    private WorkspaceQueryService workspaces;

    @Test
    void shouldKeepTheLastValueWhenAMeasurementFails() {
        var registry = new SimpleMeterRegistry();
        var gauges = GaugeFixtures.stored(registry);
        new OwnerlessWorkspaceMeter(workspaces, gauges);
        var gauge = registry.get(WorkspaceMetrics.WORKSPACE_OWNERLESS).gauge();
        assertThat(gauge.value()).isNaN();

        when(workspaces.countWithoutActiveOwner()).thenReturn(2L).thenThrow(new IllegalStateException("no database"));
        gauges.sample();
        gauges.sample();

        assertThat(gauge.value()).isEqualTo(2);
    }
}
