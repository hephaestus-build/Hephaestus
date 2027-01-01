package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionStateTest extends BaseUnitTest {

    @Test
    void activeCanTransitionToUninstalled() {
        assertThat(ConnectionState.ACTIVE.canTransitionTo(ConnectionState.DISCONNECTED))
                .isTrue();
        assertThat(ConnectionState.ACTIVE.canTransitionTo(ConnectionState.ACTIVE))
                .isFalse();
    }

    @Test
    void uninstalledCanTransitionToActive() {
        assertThat(ConnectionState.DISCONNECTED.canTransitionTo(ConnectionState.ACTIVE))
                .isTrue();
        assertThat(ConnectionState.DISCONNECTED.canTransitionTo(ConnectionState.DISCONNECTED))
                .isFalse();
    }
}
