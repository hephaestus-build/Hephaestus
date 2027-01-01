package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConnectionStrategiesTest extends BaseUnitTest {

    @Test
    void shouldRefuseTwoStrategiesForOneTool() {
        var first = strategy(IntegrationKind.SLACK);
        var second = strategy(IntegrationKind.SLACK);
        assertThatThrownBy(() -> new ConnectionStrategies(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SLACK");
    }

    @Test
    void shouldSayThatAToolHasNoStrategyInsteadOfAnotherOne() {
        var slack = strategy(IntegrationKind.SLACK);
        var strategies = new ConnectionStrategies(List.of(slack));
        assertThat(strategies.require(IntegrationKind.SLACK)).isSameAs(slack);
        assertThat(strategies.find(IntegrationKind.OUTLINE)).isEmpty();
        assertThatThrownBy(() -> strategies.require(IntegrationKind.OUTLINE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OUTLINE");
    }

    private static ConnectionStrategy strategy(IntegrationKind kind) {
        var strategy = mock(ConnectionStrategy.class);
        when(strategy.kind()).thenReturn(kind);
        return strategy;
    }
}
