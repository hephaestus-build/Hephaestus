package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SettingsRow;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLinkableConnections.LinkableConnection;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceLinkableConnectionsAdapterTest extends BaseUnitTest {

    @Mock
    private ConnectionRepository connections;

    @Test
    void slackAndOutlineConnectionsAreLinkableAndSourceConnectionsAreNot() {
        when(connections.findSettingsRows(
                        1L, List.of(IntegrationKind.GITHUB, IntegrationKind.SLACK, IntegrationKind.OUTLINE)))
                .thenReturn(List.of(
                        new SettingsRow(
                                7L,
                                IntegrationKind.GITHUB,
                                ConnectionState.ACTIVE,
                                new GitHubPatConfig(null),
                                "org",
                                null),
                        new SettingsRow(
                                8L,
                                IntegrationKind.SLACK,
                                ConnectionState.DISCONNECTED,
                                new SlackConfig("T123", "Engineering", null),
                                "ignored",
                                "Team chat"),
                        new SettingsRow(
                                9L,
                                IntegrationKind.OUTLINE,
                                ConnectionState.ACTIVE,
                                new OutlineConfig("https://docs.example.org", "team"),
                                "team",
                                null)));

        var settings = List.of(
                new ConnectionSettingsType(IntegrationKind.GITHUB, "GITHUB_APP", GitHubAppConfig.class),
                new ConnectionSettingsType(IntegrationKind.GITHUB, "GITHUB_PAT", GitHubPatConfig.class),
                new ConnectionSettingsType(IntegrationKind.SLACK, "SLACK", SlackConfig.class),
                new ConnectionSettingsType(IntegrationKind.OUTLINE, "OUTLINE", OutlineConfig.class));
        assertThat(new WorkspaceLinkableConnectionsAdapter(connections, settings).of(1L))
                .containsExactly(
                        new LinkableConnection(
                                8L,
                                IntegrationKind.SLACK,
                                false,
                                "https://slack.com",
                                "T123",
                                "Engineering",
                                "Team chat"),
                        new LinkableConnection(
                                9L, IntegrationKind.OUTLINE, true, "https://docs.example.org", "team", null, null));
    }
}
