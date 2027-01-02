package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ConnectionLifecycleTest extends BaseUnitTest {
    private static final Instant FIRST = Instant.ofEpochSecond(1_800_000_000);
    private static final Instant LATER = FIRST.plusSeconds(1);

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldRaiseTheGenerationWithEachStartAndEnd(IntegrationKind kind) {
        var connection = connection(kind);

        connection.connect(FIRST);
        assertState(connection, ConnectionState.ACTIVE, 1);
        assertThat(connection.getActivatedAt()).isEqualTo(FIRST);

        connection.end();
        assertState(connection, ConnectionState.DISCONNECTED, 2);

        assertThat(connection.getActivatedAt()).isEqualTo(FIRST);

        connection.connect(LATER);
        assertState(connection, ConnectionState.ACTIVE, 3);
        assertThat(connection.getActivatedAt()).isEqualTo(LATER);
    }

    @Test
    void shouldRefuseTheStateThatTheConnectionAlreadyHas() {
        var connection = connection(IntegrationKind.GITHUB);
        assertThatThrownBy(() -> connection.end()).isInstanceOf(IllegalStateException.class);
        assertState(connection, ConnectionState.DISCONNECTED, 0);

        connection.connect(FIRST);
        assertThatThrownBy(() -> connection.connect(LATER)).isInstanceOf(IllegalStateException.class);
        assertState(connection, ConnectionState.ACTIVE, 1);
        assertThat(connection.getActivatedAt()).isEqualTo(FIRST);
    }

    private static void assertState(Connection connection, ConnectionState state, long generation) {
        assertThat(connection.getState()).isEqualTo(state);
        assertThat(connection.getLifecycleGeneration()).isEqualTo(generation);
    }

    private static Connection connection(IntegrationKind kind) {
        ConnectionConfig config = switch (kind.name()) {
            case "GITHUB" -> new GitHubAppConfig(100L, null);
            case "GITLAB" -> new GitLabConfig("https://gitlab.com", 42L, null);
            case "SLACK" -> new SlackConfig("T1", "Course", null);
            case "FIGMA" -> TestTool.figma("writer");
            case "OUTLINE" -> new OutlineConfig("https://outline.example.test", null);
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
        return new Connection(1L, kind, config);
    }
}
