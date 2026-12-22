package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionSourceReaderTest extends BaseUnitTest {
    private final ConnectionRepository connectionRepository = mock(ConnectionRepository.class);
    private final ConnectionSourceReader service = new ConnectionSourceReader(connectionRepository);

    /**
     * A hand-rolled stub, not a Mockito mock: the projections are constructed inside the
     * argument list of the outer {@code when(...)}, and a nested {@code when()} there trips
     * {@code UnfinishedStubbingException}.
     */
    private ConnectionRepository.OutlineSubscriptionProjection projection(Long workspaceId, @Nullable String route) {
        return new ConnectionRepository.OutlineSubscriptionProjection() {
            @Override
            public long getConnectionId() {
                return 17L;
            }

            @Override
            public @Nullable String getOrigin() {
                return getServerUrl();
            }

            @Override
            public @Nullable String getTeamId() {
                return null;
            }

            @Override
            public Long getWorkspaceId() {
                return workspaceId;
            }

            @Override
            public String getServerUrl() {
                return "https://wiki.example.com";
            }

            @Override
            public @Nullable String getRoute() {
                return route;
            }
        };
    }

    @Test
    void resolvesTheMatchingSubscriptionToItsWorkspaceAndRoute() {
        when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-b"))
                .thenReturn(List.of(projection(2L, "key/route-b")));

        var resolved = service.findOutlineSubscription("sub-b", "key/route-b");

        assertThat(resolved).isPresent();
        assertThat(resolved.get().workspaceId()).isEqualTo(2L);
        assertThat(resolved.get().serverUrl()).isEqualTo("https://wiki.example.com");
    }

    @Test
    void resolvesWithASingleIndexedLookupAndNeverEnumeratesTheFleet() {
        when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-b"))
                .thenReturn(List.of(projection(2L, "key/route-b")));

        service.findOutlineSubscription("sub-b", "key/route-b");

        verify(connectionRepository, times(1)).findOutlineSubscriptionsBySubscriptionId("sub-b");
        // Never the 1+N amplifier: fleet enumeration + a per-workspace config fetch.
        verify(connectionRepository, never()).findWorkspaceIdsByKindAndState(any(), any());
        verify(connectionRepository, never())
                .findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(anyLong(), any(), any());
    }

    @Test
    void aForgedSubscriptionIdResolvesToNoRoute() {
        when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("forged"))
                .thenReturn(List.of());

        assertThat(service.findOutlineSubscription("forged", "key/route-b")).isEmpty();
    }

    @Test
    void aDeliveryForWorkspaceANeverSelectsWorkspaceBsRoute() {
        when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-a"))
                .thenReturn(List.of(projection(1L, "key/route-a")));
        when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-b"))
                .thenReturn(List.of(projection(2L, "key/route-b")));

        assertThat(service.findOutlineSubscription("sub-a", "key/route-b")).isEmpty();
        assertThat(service.findOutlineSubscription("sub-a", "key/route-a")
                        .orElseThrow()
                        .workspaceId())
                .isEqualTo(1L);
        assertThat(service.findOutlineSubscription("sub-b", "key/route-b")
                        .orElseThrow()
                        .workspaceId())
                .isEqualTo(2L);
    }

    @Test
    void failsClosedWhenTwoActiveConnectionsClaimTheSameSubscriptionId() {
        when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-dup"))
                .thenReturn(List.of(projection(1L, "key/route-a"), projection(2L, "key/route-b")));

        assertThat(service.findOutlineSubscription("sub-dup", "key/route-b")).isEmpty();
    }

    @Test
    void isEmptyWhenTheSubscriptionMatchesButNoRouteIsStored() {
        when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-a"))
                .thenReturn(List.of(projection(1L, null)));

        assertThat(service.findOutlineSubscription("sub-a", "key/route-a")).isEmpty();
    }

    @Test
    void aBlankSubscriptionIdCountsAsNoSubscription() {
        when(connectionRepository.findSources(1L, null))
                .thenReturn(List.of(outlineRow(17L, " "), outlineRow(18L, null), outlineRow(19L, "sub-c")));

        assertThat(service.findActiveOutline(1L))
                .extracting(OutlineSource::webhookRegistered)
                .containsExactly(false, false, true);
    }

    private static ConnectionRepository.SourceRow outlineRow(long id, @Nullable String subscriptionId) {
        return new ConnectionRepository.SourceRow(
                id,
                IntegrationState.ACTIVE,
                new ConnectionConfig.OutlineConfig("https://wiki.example.com", subscriptionId, null, Set.of()),
                "team-" + id,
                "https://wiki.example.com",
                null);
    }

    @Test
    void isEmptyForABlankSubscriptionWithoutTouchingTheDatabase() {
        assertThat(service.findOutlineSubscription(null, "key/route-b")).isEmpty();
        assertThat(service.findOutlineSubscription("  ", "key/route-b")).isEmpty();

        verify(connectionRepository, never()).findOutlineSubscriptionsBySubscriptionId(any());
    }
}
