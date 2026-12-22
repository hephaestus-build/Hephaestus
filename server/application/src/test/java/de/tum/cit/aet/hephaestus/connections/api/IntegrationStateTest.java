package de.tum.cit.aet.hephaestus.connections.api;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class IntegrationStateTest extends BaseUnitTest {

    @Test
    void activeCanTransitionToUninstalled() {
        assertThat(IntegrationState.ACTIVE.canTransitionTo(IntegrationState.UNINSTALLED))
                .isTrue();
        assertThat(IntegrationState.ACTIVE.canTransitionTo(IntegrationState.ACTIVE))
                .isFalse();
    }

    @Test
    void uninstalledCanTransitionToActive() {
        assertThat(IntegrationState.UNINSTALLED.canTransitionTo(IntegrationState.ACTIVE))
                .isTrue();
        assertThat(IntegrationState.UNINSTALLED.canTransitionTo(IntegrationState.UNINSTALLED))
                .isFalse();
    }
}
