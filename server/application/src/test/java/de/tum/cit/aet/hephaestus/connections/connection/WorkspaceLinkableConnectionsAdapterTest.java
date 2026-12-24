package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SettingsRow;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLinkableConnections.LinkableConnection;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceLinkableConnectionsAdapterTest extends BaseUnitTest {

    private static final Set<IntegrationKind> KINDS =
            Set.of(IntegrationKind.GITHUB, IntegrationKind.SLACK, IntegrationKind.OUTLINE);

    @Mock
    private ConnectionRepository connections;

    @Mock
    private IntegrationCatalog tools;

    @Test
    void slackAndOutlineConnectionsAreLinkableAndSourceConnectionsAreNot() {
        when(tools.readableKinds()).thenReturn(KINDS);
        when(connections.findSettingsRows(1L, KINDS))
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

        assertThat(new WorkspaceLinkableConnectionsAdapter(connections, tools).of(1L))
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
