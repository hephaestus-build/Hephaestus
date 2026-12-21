package de.tum.cit.aet.hephaestus.connections.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class SlackBindingsTest extends BaseUnitTest {
    private final ConnectionRepository connectionRepository = mock(ConnectionRepository.class);
    private final SlackWorkspaceResolver bindings = new SlackWorkspaceResolver(
            connectionRepository, mock(ConnectionQueries.class), mock(ActiveConnectionGuard.class));

    private static ConnectionRepository.LiveOwner live(long workspaceId, IntegrationState state) {
        return new ConnectionRepository.LiveOwner(workspaceId, state);
    }

    @Test
    void shouldResolveExactlyOneActiveWorkspaceAndRefuseAnAmbiguousProviderInstance() {
        when(connectionRepository.findLiveOwners(eq(IntegrationKind.SLACK), eq("T1"), any()))
                .thenReturn(List.of())
                .thenReturn(List.of(live(1L, IntegrationState.ACTIVE)))
                .thenReturn(List.of(live(1L, IntegrationState.ACTIVE), live(2L, IntegrationState.ACTIVE)))
                .thenReturn(List.of(live(3L, IntegrationState.SUSPENDED)));
        assertThat(bindings.resolveWorkspaceId("T1")).isEmpty();
        assertThat(bindings.resolveWorkspaceId("T1")).contains(1L);
        assertThat(bindings.resolveWorkspaceId("T1")).isEmpty();
        assertThat(bindings.resolveWorkspaceId("T1")).isEmpty();
    }

    @Test
    void shouldDecideWhoOwnsAnInstanceWithOneReadIncludingASuspendedConnection() {
        when(connectionRepository.findLiveOwners(eq(IntegrationKind.SLACK), eq("T1"), any()))
                .thenReturn(List.of(live(3L, IntegrationState.SUSPENDED)))
                .thenReturn(List.of(live(1L, IntegrationState.ACTIVE), live(3L, IntegrationState.SUSPENDED)))
                .thenReturn(List.of(live(3L, IntegrationState.SUSPENDED), live(4L, IntegrationState.SUSPENDED)));

        assertThat(bindings.resolveWorkspaceIdForUninstall("T1")).contains(3L);
        assertThat(bindings.resolveWorkspaceIdForUninstall("T1")).contains(1L);
        assertThat(bindings.resolveWorkspaceIdForUninstall("T1")).isEmpty();
        // Each decision is one read: no second read can see another state.
        verify(connectionRepository, times(3)).findLiveOwners(eq(IntegrationKind.SLACK), eq("T1"), any());
    }
}
