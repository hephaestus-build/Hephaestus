package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConnectableToolTest extends BaseUnitTest {

    @Test
    void shouldTakeTheToolsOwnPathAndThePathsBelowIt() {
        var paths = Set.of("/webhooks/slack", "/webhooks/slack/interactivity", "/webhooks/slack/**");

        assertThat(new ConnectableTool(IntegrationKind.SLACK, true, paths).webhookPaths())
                .isEqualTo(paths);
    }

    @Test
    void shouldOpenNoPathForAToolThatDeclaresNone() {
        assertThat(new ConnectableTool(IntegrationKind.SLACK, true).webhookPaths())
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"/**", "/webhooks/**", "/webhooks/github", "/webhooks/slack*", "/webhooks/slackers", "/api/user"
            })
    void shouldRefuseADeclarationOutsideTheToolsOwnPath(String path) {
        assertThatThrownBy(() -> new ConnectableTool(IntegrationKind.SLACK, true, Set.of(path)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SLACK declares the webhook path " + path + ", which is not /webhooks/slack or below it");
    }

    /** The erasure of one connection would take the rows of the others with it. */
    @Test
    void shouldRefuseSeveralConnectionsForAToolWhoseRowsDoNotNameTheirs() {
        assertThatThrownBy(() -> new ConnectableTool(IntegrationKind.SLACK, true, Set.of(), null, false, false, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SLACK allows several connections, but its stored rows do not name their connection");
    }
}
