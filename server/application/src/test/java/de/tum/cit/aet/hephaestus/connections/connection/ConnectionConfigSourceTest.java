package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionConfigSourceTest {

    @Test
    void keepsTheRecordedUrlWhenComparingOrigins() {
        String recorded = "https://GIT.example.test:443/";
        var config = new ConnectionConfig.GitHubPatConfig(null, recorded, Set.of());

        assertThat(config.sourceNamespace(IntegrationKind.GITHUB).orElseThrow().serverUrl())
                .isEqualTo(recorded);
        assertThat(config.sourceOrigin(IntegrationKind.GITHUB)).contains("https://git.example.test");
    }

    @Test
    void distinguishesATeamOnASharedOriginFromAMemberOnlyIntegration() {
        var slack = new ConnectionConfig.SlackConfig("T1", null, null, Set.of());

        assertThat(slack.sourceOrigin(IntegrationKind.SLACK)).contains("https://slack.com");
        assertThat(new ConnectionConfig.FigmaConfig().sourceNamespace(IntegrationKind.FIGMA))
                .isEmpty();
    }

    @Test
    void shouldKeepTheScopeButNotTheTokenHistoryWhenGitLabReconnects() {
        var stopped = new ConnectionConfig.GitLabProjectExclusions(Set.of(21L), Map.of());
        String origin = "https://gitlab.example.test";
        var config = new ConnectionConfig.GitLabConfig(
                        origin,
                        42L,
                        99L,
                        Set.of("issues"),
                        new ConnectionConfig.GitLabTokenMetadata(null, Instant.EPOCH))
                .withProjectExclusions(stopped);

        var expected = new ConnectionConfig.GitLabConfig(origin, 42L, null, Set.of("issues"), null, stopped);
        assertThat(config.reconnected()).isEqualTo(expected);
        assertThat(config.withProjectHook(5L, 6L, "hash", "marker").reconnected())
                .as("the hooks of projects wait for their removal, as a group hook does")
                .isEqualTo(expected);
    }
}
