package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ConnectionLifecycleTest extends BaseUnitTest {
    /** An automatic bind may create a connection. It may not bring back one that ended. */
    @ParameterizedTest
    @EnumSource(IntegrationKind.class)
    void shouldConnectANewConnectionButNotAnEndedOneWithoutACheckAtTheProvider(IntegrationKind kind) {
        var connection = connection(kind);

        connection.connect(ConnectAuthority.NONE, "bound");
        assertState(connection, IntegrationState.ACTIVE, "bound", 1);

        connection.end("removed");
        assertState(connection, IntegrationState.UNINSTALLED, "removed", 2);

        assertThatThrownBy(() -> connection.connect(ConnectAuthority.NONE, "bound again"))
                .isInstanceOf(IllegalStateException.class);
        assertState(connection, IntegrationState.UNINSTALLED, "removed", 2);

        connection.connect(ConnectAuthority.CHECKED_AT_PROVIDER, "connected again");
        assertState(connection, IntegrationState.ACTIVE, "connected again", 3);
    }

    @ParameterizedTest
    @EnumSource(ConnectAuthority.class)
    void shouldRefuseTheStateThatTheConnectionAlreadyHas(ConnectAuthority authority) {
        var connection = connection(IntegrationKind.GITHUB);
        assertThatThrownBy(() -> connection.end("never active")).isInstanceOf(IllegalStateException.class);
        assertState(connection, IntegrationState.UNINSTALLED, null, 0);

        connection.connect(authority, "bound");
        assertThatThrownBy(() -> connection.connect(authority, "again")).isInstanceOf(IllegalStateException.class);
        assertState(connection, IntegrationState.ACTIVE, "bound", 1);
    }

    @Test
    void shouldRejectAWorkspaceBearerForFigma() {
        var figma = connection(IntegrationKind.FIGMA);
        figma.assertKindMatchesConfigSubtype();
        assertThatThrownBy(() ->
                        figma.setCredentials(new BearerToken("synthetic", null), mock(CredentialBundleConverter.class)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(figma.hasCredentials()).isFalse();
        assertThat(figma.getConfig().enabledStreams()).isEmpty();
    }

    private static void assertState(
            Connection connection, IntegrationState state, @Nullable String reason, long generation) {
        assertThat(connection.getState()).isEqualTo(state);
        assertThat(connection.getStateReason()).isEqualTo(reason);
        assertThat(connection.getLifecycleGeneration()).isEqualTo(generation);
    }

    private static Connection connection(IntegrationKind kind) {
        ConnectionConfig config = switch (kind) {
            case GITHUB -> new ConnectionConfig.GitHubAppConfig(100L, null, "course", null, Set.of());
            case GITLAB -> new ConnectionConfig.GitLabConfig("https://gitlab.com", 42L, null, Set.of(), null);
            case SLACK -> new ConnectionConfig.SlackConfig("T1", "Course", null, Set.of());
            case FIGMA -> new ConnectionConfig.FigmaConfig();
            case OUTLINE -> new ConnectionConfig.OutlineConfig("https://outline.example.test", null, null, Set.of());
        };
        return new Connection(1L, kind, "identity", config);
    }
}
