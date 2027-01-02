package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConnectionStrategyCheckTest extends BaseUnitTest {
    private static final IntegrationKind TOOL = IntegrationKind.OUTLINE;

    @Test
    void shouldAcceptAToolThatIsTurnedOnAndCanConnect() {
        assertThatCode(check(true, TOOL)::validate).doesNotThrowAnyException();
    }

    @Test
    void shouldLeaveOutAToolThatIsTurnedOff() {
        assertThatCode(check(false)::validate).doesNotThrowAnyException();
    }

    @Test
    void shouldNameAToolThatIsTurnedOnButCannotConnect() {
        assertThatThrownBy(check(true)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageEndingWith("- OUTLINE has no ConnectionStrategy bean");
    }

    @Test
    void shouldNameAToolThatConnectsButIsOnNoList() {
        assertThatThrownBy(check(false, IntegrationKind.FIGMA)::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageEndingWith("- FIGMA has a ConnectionStrategy bean, but no ConnectableTool bean");
    }

    /** The tool is connectable, whether the instance turns it on or not. */
    private static ConnectionStrategyCheck check(boolean turnedOn, IntegrationKind... withStrategy) {
        return new ConnectionStrategyCheck(
                List.of(new ConnectableTool(TOOL, turnedOn)),
                new ConnectionStrategies(Arrays.stream(withStrategy)
                        .map(ConnectionStrategyCheckTest::strategy)
                        .toList()));
    }

    private static ConnectionStrategy strategy(IntegrationKind kind) {
        var strategy = mock(ConnectionStrategy.class);
        when(strategy.kind()).thenReturn(kind);
        return strategy;
    }
}
