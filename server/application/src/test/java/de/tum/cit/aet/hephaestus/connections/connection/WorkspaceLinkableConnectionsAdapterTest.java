package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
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
    private ConnectionQueries connections;

    @Test
    void slackAndOutlineConnectionsAreLinkableAndSourceConnectionsAreNot() {
        when(connections.findByWorkspaceId(1L))
                .thenReturn(List.of(
                        new ConnectionView(
                                7L,
                                IntegrationKind.GITHUB,
                                ConnectionState.ACTIVE,
                                new GitHubPatConfig(null),
                                "org",
                                null),
                        new ConnectionView(
                                8L,
                                IntegrationKind.SLACK,
                                ConnectionState.DISCONNECTED,
                                new SlackConfig("T123", "Engineering", null),
                                "ignored",
                                "Team chat"),
                        new ConnectionView(
                                9L,
                                IntegrationKind.OUTLINE,
                                ConnectionState.ACTIVE,
                                new OutlineConfig("https://docs.example.org", "team"),
                                "team",
                                null)));

        assertThat(new WorkspaceLinkableConnectionsAdapter(connections).of(1L))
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
