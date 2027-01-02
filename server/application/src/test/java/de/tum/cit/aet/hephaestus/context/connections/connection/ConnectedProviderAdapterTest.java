package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.SettingsRow;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider.LinkableConnection;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider.Listing;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class ConnectedProviderAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE = 5L;
    private static final Set<IntegrationKind> KINDS = IntegrationKind.linked().collect(Collectors.toSet());
    private static final String SELF_HOSTED_GITLAB = "https://gitlab.example.org";

    @Mock
    private ActiveConnections sources;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private IntegrationCatalog tools;

    private final SystemSecrets secrets = TestSystemSecrets.systemSecrets(TestSystemSecrets.DEFAULT_KEY);
    private ConnectedProviderAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new ConnectedProviderAdapter(
                sources,
                new RepositorySourceQuery(sources, identityProviders, connections, tools),
                connections,
                tools,
                secrets);
        lenient().when(tools.readableKinds()).thenReturn(KINDS);
    }

    @Test
    void aGitHubAppNamesItsServer() {
        when(sources.activeSources(WORKSPACE)).thenReturn(List.of(gitHubApp(1L, 7L)));

        assertThat(adapter.activeSources(WORKSPACE))
                .contains(new ConnectedProvider.Provider(1L, IntegrationKind.GITHUB, "https://github.com", false));
    }

    @Test
    void shouldNameTheProviderOfEachWorkspaceAndOmitSettingsOfAnotherProvider() {
        when(connections.findActiveWorkspaceConfigs(List.of(5L, 6L, 7L), KINDS))
                .thenReturn(List.of(gitLabRow(5L, IntegrationKind.GITLAB), gitLabRow(6L, IntegrationKind.GITHUB)));

        var listings = adapter.findAll(List.of(5L, 6L, 7L));
        assertThat(listings).containsOnlyKeys(5L, 6L, 7L);
        assertThat(Objects.requireNonNull(listings.get(5L)).scmKinds()).containsExactly(IntegrationKind.GITLAB);
        assertThat(listings.get(6L)).isEqualTo(new Listing(Set.of(), Set.of(), List.of(), List.of(), List.of()));
        assertThat(listings.get(7L)).isEqualTo(new Listing(Set.of(), Set.of(), List.of(), List.of(), List.of()));
    }

    @Test
    void shouldNameEachConnectionWhenSeveralAreActive() {
        when(sources.activeSources(WORKSPACE))
                .thenReturn(List.of(gitHubApp(1L, 7L), gitLab(2L, 3L, SELF_HOSTED_GITLAB)));
        assertThat(adapter.activeSources(WORKSPACE))
                .containsExactly(
                        new ConnectedProvider.Provider(1L, IntegrationKind.GITHUB, "https://github.com", false),
                        new ConnectedProvider.Provider(2L, IntegrationKind.GITLAB, SELF_HOSTED_GITLAB, false));
    }

    @Test
    void shouldListBothSourcesWithoutPickingOneForTheInstanceOverview() {
        when(connections.findActiveWorkspaceConfigs(List.of(5L), KINDS))
                .thenReturn(List.of(
                        gitLabRow(5L, IntegrationKind.GITLAB),
                        new WorkspaceConfigRow(
                                12L,
                                5L,
                                IntegrationKind.GITHUB,
                                null,
                                new GitHubPatConfig("https://code.example.org:8443"))));
        var listing = Objects.requireNonNull(adapter.findAll(List.of(5L)).get(5L));
        assertThat(listing.scmKinds()).containsExactlyInAnyOrder(IntegrationKind.GITLAB, IntegrationKind.GITHUB);
        assertThat(listing.sites())
                .containsExactlyInAnyOrder(
                        ProviderReference.Origin.connection(11L, IntegrationKind.GITLAB, SELF_HOSTED_GITLAB)
                                .tool(null, false),
                        ProviderReference.Origin.connection(
                                        12L, IntegrationKind.GITHUB, "https://code.example.org:8443")
                                .tool(null, false));
        verify(connections).findActiveWorkspaceConfigs(any(), any());
    }

    @Test
    void shouldKeepTheGroupNamesOnTwoSourcesAtTheSameHost() {
        when(connections.findActiveWorkspaceConfigs(List.of(WORKSPACE), KINDS))
                .thenReturn(List.of(
                        new WorkspaceConfigRow(
                                11L,
                                WORKSPACE,
                                IntegrationKind.GITLAB,
                                "lab/robotics",
                                new GitLabConfig(SELF_HOSTED_GITLAB, 42L, null)),
                        new WorkspaceConfigRow(
                                12L,
                                WORKSPACE,
                                IntegrationKind.GITLAB,
                                "lab/graphics",
                                new GitLabConfig(SELF_HOSTED_GITLAB, 43L, null))));
        var listing = Objects.requireNonNull(adapter.findAll(List.of(WORKSPACE)).get(WORKSPACE));
        assertThat(listing.activitySources())
                .containsExactlyInAnyOrder(
                        ProviderReference.Origin.connection(11L, IntegrationKind.GITLAB, SELF_HOSTED_GITLAB)
                                .activityTool("lab/robotics", secrets),
                        ProviderReference.Origin.connection(12L, IntegrationKind.GITLAB, SELF_HOSTED_GITLAB)
                                .activityTool("lab/graphics", secrets));
    }

    @Test
    void shouldKeepAnActiveSourceWithoutGrantingBrowserAccessToAnHttpSite() {
        when(connections.findActiveWorkspaceConfigs(List.of(5L), KINDS))
                .thenReturn(List.of(new WorkspaceConfigRow(
                        12L,
                        5L,
                        IntegrationKind.GITLAB,
                        null,
                        new GitLabConfig("http://gitlab.example.org", 42L, null))));
        var listing = Objects.requireNonNull(adapter.findAll(List.of(5L)).get(5L));
        assertThat(listing.scmKinds()).containsExactly(IntegrationKind.GITLAB);
        assertThat(listing.sites()).isEmpty();
        assertThat(listing.activitySources())
                .containsExactly(
                        ProviderReference.Origin.connection(12L, IntegrationKind.GITLAB, "http://gitlab.example.org")
                                .activityTool(null, secrets));
    }

    @Test
    void shouldKeepTheLinkHostsOfAWorkspaceWithoutAProvider() {
        when(connections.findActiveWorkspaceConfigs(List.of(1L, 2L), KINDS))
                .thenReturn(List.of(
                        new WorkspaceConfigRow(
                                11L, 1L, IntegrationKind.SLACK, null, new SlackConfig("T1", "Team", null)),
                        new WorkspaceConfigRow(
                                11L,
                                1L,
                                IntegrationKind.OUTLINE,
                                null,
                                new OutlineConfig("https://docs.example.org", null)),
                        new WorkspaceConfigRow(11L, 2L, TestTool.KIND, null, new TestTool.Settings(null))));

        assertThat(adapter.findAll(List.of(1L, 2L)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        1L,
                        new Listing(
                                Set.of("slack.com", ".slack.com", "docs.example.org"),
                                Set.of(),
                                List.of(),
                                List.of(),
                                List.of(new ConnectedProvider.TeamSource(
                                        11L, IntegrationKind.SLACK, "https://slack.com", "T1", "Team"))),
                        2L,
                        new Listing(
                                Set.of(URI.create(TestTool.SERVER).getHost()),
                                Set.of(),
                                List.of(),
                                List.of(),
                                List.of())));
        verify(connections, times(1)).findActiveWorkspaceConfigs(any(), any());
    }

    @Test
    void shouldGiveEachWorkspaceItsOwnProviderAndHosts() {
        when(connections.findActiveWorkspaceConfigs(List.of(3L, 4L), KINDS))
                .thenReturn(List.of(
                        new WorkspaceConfigRow(
                                11L, 3L, IntegrationKind.GITHUB, null, new GitHubPatConfig("https://github.com")),
                        gitLabRow(4L, IntegrationKind.GITLAB)));

        assertThat(adapter.findAll(List.of(3L, 4L)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        3L,
                        new Listing(
                                Set.of("github.com"),
                                Set.of(IntegrationKind.GITHUB),
                                List.of(ProviderReference.Origin.connection(
                                                11L, IntegrationKind.GITHUB, "https://github.com")
                                        .tool(null, false)),
                                List.of(ProviderReference.Origin.connection(
                                                11L, IntegrationKind.GITHUB, "https://github.com")
                                        .activityTool(null, secrets)),
                                List.of()),
                        4L,
                        new Listing(
                                Set.of("gitlab.example.org"),
                                Set.of(IntegrationKind.GITLAB),
                                List.of(ProviderReference.Origin.connection(
                                                11L, IntegrationKind.GITLAB, SELF_HOSTED_GITLAB)
                                        .tool(null, false)),
                                List.of(ProviderReference.Origin.connection(
                                                11L, IntegrationKind.GITLAB, SELF_HOSTED_GITLAB)
                                        .activityTool(null, secrets)),
                                List.of())));
    }

    @Test
    void shouldReadNothingForNoWorkspaces() {
        assertThat(adapter.findAll(List.of())).isEmpty();
        verify(connections, never()).findActiveWorkspaceConfigs(any(), any());
    }

    private static WorkspaceConfigRow gitLabRow(long workspaceId, IntegrationKind kind) {
        return new WorkspaceConfigRow(11L, workspaceId, kind, null, new GitLabConfig(SELF_HOSTED_GITLAB, 42L, null));
    }

    @Test
    void aTokenConnectionNamesItsServer() {
        when(sources.activeSources(WORKSPACE)).thenReturn(List.of(gitHubToken(1L, "https://ghe.example.org")));

        assertThat(adapter.activeSources(WORKSPACE))
                .contains(new ConnectedProvider.Provider(1L, IntegrationKind.GITHUB, "https://ghe.example.org", false));
    }

    @Test
    void theIdentityServerIsTheOneThatTheActiveConnectionStores() {
        var source = gitLab(1L, 3L, SELF_HOSTED_GITLAB);
        active(source);

        assertThat(adapter.findIdentityServerId(WORKSPACE)).contains(source.serverId());
        verifyNoInteractions(identityProviders);
    }

    @Test
    void shouldSayWhenOnlyTheActiveSourceConnectionWasMade() {
        assertThat(adapter.findConnectedAt(WORKSPACE, 2L)).isEmpty();

        when(sources.findActive(WORKSPACE, 1L)).thenReturn(Optional.of(gitHubApp(1L, 7L)));
        var made = Instant.parse("2026-03-01T00:00:00Z");
        when(connections.findCreatedAt(1L, WORKSPACE)).thenReturn(Optional.of(made));
        assertThat(adapter.findConnectedAt(WORKSPACE, 1L)).contains(made);
    }

    @Test
    void aWorkspaceWithoutASourceNamesNothing() {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());

        assertThat(adapter.activeSources(WORKSPACE)).isEmpty();
        assertThat(adapter.findIdentityServerId(WORKSPACE)).isEmpty();
        verifyNoInteractions(identityProviders);
    }

    @Test
    void slackAndOutlineConnectionsAreLinkableAndSourceConnectionsAreNot() {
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

        assertThat(adapter.findLinkable(1L))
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

    private void active(ActiveConnection source) {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(source));
    }
}
