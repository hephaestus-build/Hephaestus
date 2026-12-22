package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.figma.FigmaConfig;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ConnectionLifecycleTest extends BaseUnitTest {
    private static final Instant FIRST = Instant.ofEpochSecond(1_800_000_000);
    private static final Instant LATER = FIRST.plusSeconds(1);

    /** An automatic bind may create a connection. It may not bring back one that ended. */
    @ParameterizedTest
    @EnumSource(IntegrationKind.class)
    void shouldConnectANewConnectionButNotAnEndedOneWithoutACheckAtTheProvider(IntegrationKind kind) {
        var connection = connection(kind);

        connection.connect(ConnectAuthority.NONE, FIRST);
        assertState(connection, IntegrationState.ACTIVE, 1);
        assertThat(connection.getActivatedAt()).isEqualTo(FIRST);

        connection.end();
        assertState(connection, IntegrationState.UNINSTALLED, 2);

        assertThatThrownBy(() -> connection.connect(ConnectAuthority.NONE, LATER))
                .isInstanceOf(IllegalStateException.class);
        assertState(connection, IntegrationState.UNINSTALLED, 2);
        assertThat(connection.getActivatedAt()).isEqualTo(FIRST);

        connection.connect(ConnectAuthority.CHECKED_AT_PROVIDER, LATER);
        assertState(connection, IntegrationState.ACTIVE, 3);
        assertThat(connection.getActivatedAt()).isEqualTo(LATER);
    }

    @ParameterizedTest
    @EnumSource(ConnectAuthority.class)
    void shouldRefuseTheStateThatTheConnectionAlreadyHas(ConnectAuthority authority) {
        var connection = connection(IntegrationKind.GITHUB);
        assertThatThrownBy(() -> connection.end()).isInstanceOf(IllegalStateException.class);
        assertState(connection, IntegrationState.UNINSTALLED, 0);

        connection.connect(authority, FIRST);
        assertThatThrownBy(() -> connection.connect(authority, LATER)).isInstanceOf(IllegalStateException.class);
        assertState(connection, IntegrationState.ACTIVE, 1);
        assertThat(connection.getActivatedAt()).isEqualTo(FIRST);
    }

    @Test
    void shouldRejectAWorkspaceBearerForFigma() {
        var figma = connection(IntegrationKind.FIGMA);
        figma.assertKindMatchesConfigSubtype();
        assertThatThrownBy(() ->
                        figma.setCredentials(new BearerToken("synthetic", null), mock(CredentialBundleConverter.class)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(figma.hasCredentials()).isFalse();
    }

    private static void assertState(Connection connection, IntegrationState state, long generation) {
        assertThat(connection.getState()).isEqualTo(state);
        assertThat(connection.getLifecycleGeneration()).isEqualTo(generation);
    }

    private static Connection connection(IntegrationKind kind) {
        ConnectionConfig config = switch (kind) {
            case GITHUB -> new GitHubAppConfig(100L, "course", null);
            case GITLAB -> new GitLabConfig("https://gitlab.com", 42L, null);
            case SLACK -> new SlackConfig("T1", "Course", null);
            case FIGMA -> new FigmaConfig();
            case OUTLINE -> new OutlineConfig("https://outline.example.test");
        };
        return new Connection(1L, kind, "identity", config);
    }
}
