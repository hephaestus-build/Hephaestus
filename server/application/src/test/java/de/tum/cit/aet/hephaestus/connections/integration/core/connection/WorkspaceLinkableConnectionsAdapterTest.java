package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLinkableConnections.LinkableConnection;
import java.util.List;
import java.util.Set;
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
                                IntegrationState.ACTIVE,
                                new ConnectionConfig.GitHubPatConfig("org", null, Set.of()),
                                "org",
                                null),
                        new ConnectionView(
                                8L,
                                IntegrationKind.SLACK,
                                IntegrationState.SUSPENDED,
                                new ConnectionConfig.SlackConfig("T123", "Engineering", null, Set.of()),
                                "ignored",
                                "Team chat"),
                        new ConnectionView(
                                9L,
                                IntegrationKind.OUTLINE,
                                IntegrationState.ACTIVE,
                                new ConnectionConfig.OutlineConfig("https://docs.example.org", null, null, Set.of()),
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
