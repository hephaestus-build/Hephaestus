package de.tum.cit.aet.hephaestus.integration.core.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.PublicWorkspaceHostProperties;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig.OutlineConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig.SlackConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository.WorkspaceMetadataRow;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceConnectionSummaries.Listing;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceConnectionSummaries.Summary;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceConnectionSummariesAdapterTest extends BaseUnitTest {

    private static final String WEBAPP = "https://hephaestus.example.org";

    @Mock
    private ConnectionRepository connections;

    private WorkspaceConnectionSummariesAdapter adapter;

    @BeforeEach
    void setUp() {
        var linkHosts = new ModelLinkHosts(connections, WEBAPP, new PublicWorkspaceHostProperties(false, ""));
        adapter = new WorkspaceConnectionSummariesAdapter(connections, linkHosts);
    }

    @Test
    void aSlackAndOutlineWorkspaceHasNoSourceKindButKeepsItsLinkHosts() {
        when(connections.findActiveWorkspaceConfigs(List.of(1L, 2L)))
                .thenReturn(List.of(
                        new WorkspaceConfigRow(
                                1L, IntegrationKind.SLACK, new SlackConfig("T1", "Team", null, Set.of())),
                        new WorkspaceConfigRow(
                                1L,
                                IntegrationKind.OUTLINE,
                                new OutlineConfig("https://docs.example.org", null, null, Set.of()))));

        assertThat(adapter.listings(List.of(1L, 2L)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        1L,
                        new Listing(
                                null, Set.of("hephaestus.example.org", "slack.com", ".slack.com", "docs.example.org")),
                        2L,
                        new Listing(null, Set.of("hephaestus.example.org"))));
        verify(connections, times(1)).findActiveWorkspaceConfigs(any());
    }

    @Test
    void theFirstSourceConnectionNamesTheSourceKind() {
        GitLabConfig gitlab = mock(GitLabConfig.class);
        when(gitlab.serverUrl()).thenReturn("https://gitlab.example.org");
        when(connections.findActiveWorkspaceConfigs(List.of(3L)))
                .thenReturn(List.of(
                        new WorkspaceConfigRow(
                                3L, IntegrationKind.GITHUB, new GitHubPatConfig("org", "https://github.com", Set.of())),
                        new WorkspaceConfigRow(3L, IntegrationKind.GITLAB, gitlab)));

        assertThat(adapter.listings(List.of(3L)))
                .containsExactlyEntriesOf(Map.of(
                        3L,
                        new Listing(
                                IntegrationKind.GITHUB,
                                Set.of("hephaestus.example.org", "github.com", "gitlab.example.org"))));
    }

    @Test
    void noWorkspacesReadNothing() {
        assertThat(adapter.listings(List.of())).isEmpty();
        verify(connections, times(0)).findActiveWorkspaceConfigs(any());
    }

    @Test
    void aGitHubAppSummaryNamesItsInstallationAndTheSlackConnection() {
        Instant linked = Instant.parse("2026-12-01T10:00:00Z");
        when(connections.findWorkspaceMetadata(4L))
                .thenReturn(List.of(
                        new WorkspaceMetadataRow(
                                10L,
                                IntegrationKind.GITHUB,
                                new GitHubAppConfig(77L, 1L, "org", "https://github.com", Set.of()),
                                linked,
                                false),
                        new WorkspaceMetadataRow(
                                11L,
                                IntegrationKind.SLACK,
                                new SlackConfig("T1", "Team", null, Set.of()),
                                linked,
                                true)));

        assertThat(adapter.of(4L))
                .isEqualTo(new Summary(
                        IntegrationKind.GITHUB, "https://github.com", 77L, linked, false, true, 11L, false));
    }

    @Test
    void aWorkspaceWithoutConnectionsHasAnEmptySummary() {
        when(connections.findWorkspaceMetadata(5L)).thenReturn(List.of());

        assertThat(adapter.of(5L)).isEqualTo(new Summary(null, null, null, null, false, false, null, false));
    }
}
