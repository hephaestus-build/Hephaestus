package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.core.PublicWorkspaceHostProperties;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries.Listing;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries.Summary;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
        var gitlab = new GitLabConfig("https://gitlab.example.org", 2L, null, Set.of(), null);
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

    @ParameterizedTest
    @MethodSource("sources")
    void aSummaryNamesTheSourceConnectionAndItsServer(IntegrationKind kind, ConnectionConfig config) {
        when(connections.findActiveWorkspaceConfigs(List.of(4L)))
                .thenReturn(List.of(
                        new WorkspaceConfigRow(
                                4L, IntegrationKind.SLACK, new SlackConfig("T1", "Team", null, Set.of())),
                        new WorkspaceConfigRow(4L, kind, config)));

        assertThat(adapter.of(4L)).isEqualTo(new Summary(kind, "https://source.example.org"));
    }

    static Stream<Arguments> sources() {
        return Stream.of(
                Arguments.of(
                        IntegrationKind.GITHUB,
                        new GitHubAppConfig(77L, 1L, "org", "https://source.example.org", Set.of())),
                Arguments.of(
                        IntegrationKind.GITHUB, new GitHubPatConfig("org", "https://source.example.org", Set.of())),
                Arguments.of(
                        IntegrationKind.GITLAB,
                        new GitLabConfig("https://source.example.org", 2L, 55L, Set.of(), null)));
    }

    @Test
    void aWorkspaceWithoutASourceConnectionHasAnEmptySummary() {
        when(connections.findActiveWorkspaceConfigs(List.of(5L)))
                .thenReturn(List.of(new WorkspaceConfigRow(
                        5L,
                        IntegrationKind.OUTLINE,
                        new OutlineConfig("https://docs.example.org", null, null, Set.of()))));

        assertThat(adapter.of(5L)).isEqualTo(new Summary(null, null));
    }
}
