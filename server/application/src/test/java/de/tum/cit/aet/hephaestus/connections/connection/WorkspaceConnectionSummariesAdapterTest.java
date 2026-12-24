package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.TestTool;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries.Listing;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceConnectionSummariesAdapterTest extends BaseUnitTest {

    private static final Set<IntegrationKind> KINDS = Set.of(IntegrationKind.values());

    @Mock
    private ConnectionRepository connections;

    @Mock
    private IntegrationCatalog tools;

    private WorkspaceConnectionSummariesAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new WorkspaceConnectionSummariesAdapter(connections, tools);
        lenient().when(tools.readableKinds()).thenReturn(KINDS);
    }

    @Test
    void aSlackAndOutlineWorkspaceHasNoSourceKindButKeepsItsLinkHosts() {
        when(connections.findActiveWorkspaceConfigs(List.of(1L, 2L), KINDS))
                .thenReturn(List.of(
                        new WorkspaceConfigRow(11L, 1L, IntegrationKind.SLACK, new SlackConfig("T1", "Team", null)),
                        new WorkspaceConfigRow(
                                11L, 1L, IntegrationKind.OUTLINE, new OutlineConfig("https://docs.example.org", null)),
                        new WorkspaceConfigRow(11L, 2L, IntegrationKind.FIGMA, new TestTool.Settings(null))));

        assertThat(adapter.listings(List.of(1L, 2L)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        1L,
                        new Listing(null, Set.of("slack.com", ".slack.com", "docs.example.org")),
                        2L,
                        new Listing(null, Set.of())));
        verify(connections, times(1)).findActiveWorkspaceConfigs(any(), any());
    }

    @Test
    void aSourceConnectionNamesTheSourceKindAndItsHost() {
        when(connections.findActiveWorkspaceConfigs(List.of(3L), KINDS)).thenReturn(List.of(gitHub(3L)));

        assertThat(adapter.listings(List.of(3L)))
                .containsExactlyEntriesOf(Map.of(3L, new Listing(IntegrationKind.GITHUB, Set.of("github.com"))));
    }

    @Test
    void twoActiveSourceConnectionsNameNoSourceKind() {
        when(connections.findActiveWorkspaceConfigs(List.of(3L), KINDS)).thenReturn(List.of(gitHub(3L), gitLab(3L)));

        assertThatIllegalStateException().isThrownBy(() -> adapter.listings(List.of(3L)));
    }

    @Test
    void twoWorkspacesCanEachHaveTheirSource() {
        when(connections.findActiveWorkspaceConfigs(List.of(3L, 4L), KINDS))
                .thenReturn(List.of(gitHub(3L), gitLab(4L)));

        assertThat(adapter.listings(List.of(3L, 4L)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        3L,
                        new Listing(IntegrationKind.GITHUB, Set.of("github.com")),
                        4L,
                        new Listing(IntegrationKind.GITLAB, Set.of("gitlab.example.org"))));
    }

    @Test
    void noWorkspacesReadNothing() {
        assertThat(adapter.listings(List.of())).isEmpty();
        verify(connections, times(0)).findActiveWorkspaceConfigs(any(), any());
    }

    private static WorkspaceConfigRow gitHub(long workspaceId) {
        return new WorkspaceConfigRow(
                11L, workspaceId, IntegrationKind.GITHUB, new GitHubPatConfig("https://github.com"));
    }

    private static WorkspaceConfigRow gitLab(long workspaceId) {
        return new WorkspaceConfigRow(
                11L, workspaceId, IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.org", 2L, null));
    }
}
