package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ConnectableKindsTest extends BaseUnitTest {

    @Test
    void shouldOfferNoSourceWhenOnlyItsStrategyIsThere() {
        var strategies = strategies(IntegrationKind.GITHUB, IntegrationKind.GITLAB);
        assertThat(new ConnectableKinds(strategies, List.of()).all()).isEmpty();
    }

    @Test
    void shouldOfferTheConfiguredSourceAndEachToolThatIsNoSource() {
        var gitlab = mock(WorkspaceProviderAvailability.class);
        when(gitlab.kind()).thenReturn(IntegrationKind.GITLAB);
        when(gitlab.hintUrl()).thenReturn(Optional.of("https://gitlab.example.org"));
        var strategies = strategies(IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.SLACK);
        assertThat(new ConnectableKinds(strategies, List.of(gitlab)).all())
                .containsExactlyInAnyOrder(IntegrationKind.GITLAB, IntegrationKind.SLACK);
    }

    @Test
    void shouldReconnectOnlyAnEnabledSourceWhoseStrategyCanDoIt() {
        var gitlab = mock(WorkspaceProviderAvailability.class);
        when(gitlab.kind()).thenReturn(IntegrationKind.GITLAB);
        when(gitlab.hintUrl()).thenReturn(Optional.of("https://gitlab.example.org"));
        var strategies = strategies(IntegrationKind.GITLAB, IntegrationKind.SLACK);
        when(strategies.require(IntegrationKind.GITLAB).reconnectsSource()).thenReturn(true);

        var offered = new ConnectableKinds(strategies, List.of(gitlab));
        assertThat(offered.reconnects(IntegrationKind.GITLAB)).isTrue();
        assertThat(offered.reconnects(IntegrationKind.SLACK)).isFalse();
        assertThat(new ConnectableKinds(strategies, List.of()).reconnects(IntegrationKind.GITLAB))
                .isFalse();
    }

    private static ConnectionStrategies strategies(IntegrationKind... kinds) {
        return new ConnectionStrategies(List.of(kinds).stream()
                .<ConnectionStrategy>map(kind -> {
                    var strategy = mock(ConnectionStrategy.class);
                    when(strategy.kind()).thenReturn(kind);
                    return strategy;
                })
                .toList());
    }
}
