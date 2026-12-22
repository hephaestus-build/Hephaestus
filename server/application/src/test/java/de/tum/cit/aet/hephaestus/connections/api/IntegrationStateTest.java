package de.tum.cit.aet.hephaestus.connections.api;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class IntegrationStateTest extends BaseUnitTest {

    @Test
    void pendingCanTransitionToActiveOrUninstalled() {
        assertThat(IntegrationState.PENDING.canTransitionTo(IntegrationState.ACTIVE))
                .isTrue();
        assertThat(IntegrationState.PENDING.canTransitionTo(IntegrationState.UNINSTALLED))
                .isTrue();
    }

    @Test
    void activeCanOnlyTransitionToUninstalled() {
        assertThat(IntegrationState.ACTIVE.canTransitionTo(IntegrationState.UNINSTALLED))
                .isTrue();
        assertThat(IntegrationState.ACTIVE.canTransitionTo(IntegrationState.PENDING))
                .isFalse();
    }

    @Test
    void shouldNameTheReconnectEdgeAndKeepOtherDisconnectedMovesIllegal() {
        assertThat(IntegrationState.UNINSTALLED.transitionTo(IntegrationState.ACTIVE))
                .contains(IntegrationState.Transition.RECONNECT);
        assertThat(IntegrationState.UNINSTALLED.canTransitionTo(IntegrationState.PENDING))
                .isFalse();
        assertThat(IntegrationState.UNINSTALLED.canTransitionTo(IntegrationState.UNINSTALLED))
                .isFalse();
    }
}
