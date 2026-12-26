package de.tum.cit.aet.hephaestus.connections.connection;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.TestTool;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SettingsRow;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider.LinkableConnection;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider.Listing;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

class ConnectedProviderAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE = 5L;
    private static final Set<IntegrationKind> KINDS = Set.of(IntegrationKind.values());
    private static final String SELF_HOSTED_GITLAB = "https://gitlab.example.org";

    @Mock
    private ActiveConnections sources;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private IntegrationCatalog tools;

    private ConnectedProviderAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new ConnectedProviderAdapter(sources, identityProviders, connections, tools);
        lenient().when(tools.readableKinds()).thenReturn(KINDS);
    }

    @Test
    void aGitHubAppNamesItsServer() {
        active(gitHubApp(1L, 7L));

        assertThat(adapter.find(WORKSPACE))
                .contains(new ConnectedProvider.Provider(IntegrationKind.GITHUB, "https://github.com"));
    }

    @Test
    void shouldNameTheProviderOfEachWorkspaceAndOmitSettingsOfAnotherProvider() {
        when(connections.findActiveWorkspaceConfigs(List.of(5L, 6L, 7L), KINDS))
                .thenReturn(List.of(gitLabRow(5L, IntegrationKind.GITLAB), gitLabRow(6L, IntegrationKind.GITHUB)));

        assertThat(adapter.findAll(List.of(5L, 6L, 7L)))
                .containsOnlyKeys(5L, 6L, 7L)
                .extractingFromEntries(entry -> entry.getValue().kind())
                .containsExactlyInAnyOrder(IntegrationKind.GITLAB, null, null);
    }

    /** Settings of another provider name no source, but the row still counts as a second active connection. */
    @ParameterizedTest
    @EnumSource(names = {"GITHUB", "GITLAB"})
    void shouldChooseNoneOfTwoActiveSourcesOfOneWorkspace(IntegrationKind second) {
        when(connections.findActiveWorkspaceConfigs(List.of(5L), KINDS))
                .thenReturn(List.of(gitLabRow(5L, IntegrationKind.GITLAB), gitLabRow(5L, second)));

        assertThatThrownBy(() -> adapter.findAll(List.of(5L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(SourceConnectionReader.TWO_ACTIVE);
    }

    @Test
    void shouldKeepTheLinkHostsOfAWorkspaceWithoutAProvider() {
        when(connections.findActiveWorkspaceConfigs(List.of(1L, 2L), KINDS))
                .thenReturn(List.of(
                        new WorkspaceConfigRow(11L, 1L, IntegrationKind.SLACK, new SlackConfig("T1", "Team", null)),
                        new WorkspaceConfigRow(
                                11L, 1L, IntegrationKind.OUTLINE, new OutlineConfig("https://docs.example.org", null)),
                        new WorkspaceConfigRow(11L, 2L, IntegrationKind.FIGMA, new TestTool.Settings(null))));

        assertThat(adapter.findAll(List.of(1L, 2L)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        1L,
                        new Listing(null, Set.of("slack.com", ".slack.com", "docs.example.org")),
                        2L,
                        new Listing(null, Set.of())));
        verify(connections, times(1)).findActiveWorkspaceConfigs(any(), any());
    }

    @Test
    void shouldGiveEachWorkspaceItsOwnProviderAndHosts() {
        when(connections.findActiveWorkspaceConfigs(List.of(3L, 4L), KINDS))
                .thenReturn(List.of(
                        new WorkspaceConfigRow(
                                11L, 3L, IntegrationKind.GITHUB, new GitHubPatConfig("https://github.com")),
                        gitLabRow(4L, IntegrationKind.GITLAB)));

        assertThat(adapter.findAll(List.of(3L, 4L)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        3L,
                        new Listing(IntegrationKind.GITHUB, Set.of("github.com")),
                        4L,
                        new Listing(IntegrationKind.GITLAB, Set.of("gitlab.example.org"))));
    }

    @Test
    void shouldReadNothingForNoWorkspaces() {
        assertThat(adapter.findAll(List.of())).isEmpty();
        verify(connections, never()).findActiveWorkspaceConfigs(any(), any());
    }

    private static WorkspaceConfigRow gitLabRow(long workspaceId, IntegrationKind kind) {
        return new WorkspaceConfigRow(11L, workspaceId, kind, new GitLabConfig(SELF_HOSTED_GITLAB, 42L, null));
    }

    @Test
    void aTokenConnectionNamesItsServer() {
        active(gitHubToken(1L, "https://ghe.example.org"));

        assertThat(adapter.find(WORKSPACE))
                .contains(new ConnectedProvider.Provider(IntegrationKind.GITHUB, "https://ghe.example.org"));
    }

    @Test
    void theIdentityProviderIsTheOneOfTheActiveKindAndServer() {
        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB));
        when(identityProviders.findId(IdentityProviderType.GITLAB, SELF_HOSTED_GITLAB))
                .thenReturn(Optional.of(9L));

        assertThat(adapter.findIdentityProviderId(WORKSPACE)).contains(9L);
    }

    @Test
    void shouldSayWhenOnlyTheActiveSourceConnectionWasMade() {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());
        assertThat(adapter.findConnectedAt(WORKSPACE)).isEmpty();

        active(gitHubApp(1L, 7L));
        var made = Instant.parse("2026-03-01T00:00:00Z");
        when(connections.findCreatedAt(1L, WORKSPACE)).thenReturn(Optional.of(made));
        assertThat(adapter.findConnectedAt(WORKSPACE)).contains(made);
    }

    @Test
    void aWorkspaceWithoutASourceNamesNothing() {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());

        assertThat(adapter.find(WORKSPACE)).isEmpty();
        assertThat(adapter.findIdentityProviderId(WORKSPACE)).isEmpty();
        verifyNoInteractions(identityProviders);
    }

    @Test
    void anActiveGitLabConnectionSyncsMembers() {
        when(connections.findViewsByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(view(IntegrationKind.GITLAB, ConnectionState.ACTIVE)));

        assertThat(adapter.syncsMembers(WORKSPACE)).isTrue();
    }

    @Test
    void anUninstalledSourceAndAnActiveSlackConnectionSyncNoMembers() {
        when(connections.findViewsByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(
                        view(IntegrationKind.GITHUB, ConnectionState.DISCONNECTED),
                        view(IntegrationKind.SLACK, ConnectionState.ACTIVE)));

        assertThat(adapter.syncsMembers(WORKSPACE)).isFalse();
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

    private static ConnectionView view(IntegrationKind kind, ConnectionState state) {
        return new ConnectionView(1L, kind, state, null, null);
    }
}
