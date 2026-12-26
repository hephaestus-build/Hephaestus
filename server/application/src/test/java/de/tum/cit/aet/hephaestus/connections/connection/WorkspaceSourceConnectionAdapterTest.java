package de.tum.cit.aet.hephaestus.connections.connection;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection.SourceInstance;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection.SyncCredential;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection.SyncPause;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

class WorkspaceSourceConnectionAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE = 5L;
    private static final String SELF_HOSTED_GITLAB = "https://gitlab.example.org";

    @Mock
    private ActiveConnections sources;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private ConnectionQueries connectionQueries;

    @Mock
    private ConnectionRepository connections;

    private WorkspaceSourceConnectionAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new WorkspaceSourceConnectionAdapter(sources, identityProviders, connectionQueries, connections);
    }

    @Test
    void theProblemsOfTheConnectionSayWhyASyncPauses() {
        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB, ConnectionProblemType.CREDENTIAL_REFUSED));
        assertThat(adapter.syncPause(WORKSPACE)).contains(SyncPause.CREDENTIAL_REFUSED);

        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB, ConnectionProblemType.PROVIDER_SUSPENDED));
        assertThat(adapter.syncPause(WORKSPACE)).contains(SyncPause.PROVIDER_SUSPENDED);

        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB));
        assertThat(adapter.syncPause(WORKSPACE)).isEmpty();
    }

    @Test
    void aGitHubAppNamesItsServerAndItsInstallation() {
        active(gitHubApp(1L, 7L));

        assertThat(adapter.activeKind(WORKSPACE)).contains(IntegrationKind.GITHUB);
        assertThat(adapter.activeInstance(WORKSPACE))
                .contains(new SourceInstance(IntegrationKind.GITHUB, "https://github.com"));
        assertThat(adapter.appInstallationId(WORKSPACE)).contains(7L);
    }

    @Test
    void shouldNameTheSourceOfEachWorkspaceAndOmitSettingsOfAnotherProvider() {
        when(connections.findActiveWorkspaceConfigs(List.of(5L, 6L, 7L), SourceConnectionReader.SOURCE_KINDS))
                .thenReturn(List.of(gitLabRow(5L, IntegrationKind.GITLAB), gitLabRow(6L, IntegrationKind.GITHUB)));

        assertThat(adapter.activeKinds(List.of(5L, 6L, 7L))).isEqualTo(Map.of(5L, IntegrationKind.GITLAB));
    }

    /** Settings of another provider name no source, but the row still counts as a second active connection. */
    @ParameterizedTest
    @EnumSource(names = {"GITHUB", "GITLAB"})
    void shouldChooseNoneOfTwoActiveSourcesOfOneWorkspace(IntegrationKind second) {
        when(connections.findActiveWorkspaceConfigs(List.of(5L), SourceConnectionReader.SOURCE_KINDS))
                .thenReturn(List.of(gitLabRow(5L, IntegrationKind.GITLAB), gitLabRow(5L, second)));

        assertThatThrownBy(() -> adapter.activeKinds(List.of(5L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(SourceConnectionReader.TWO_ACTIVE);
    }

    private static WorkspaceConfigRow gitLabRow(long workspaceId, IntegrationKind kind) {
        return new WorkspaceConfigRow(11L, workspaceId, kind, new GitLabConfig(SELF_HOSTED_GITLAB, 42L, null));
    }

    @Test
    void aTokenConnectionNamesItsServerAndNoInstallation() {
        active(gitHubToken(1L, "https://ghe.example.org"));

        assertThat(adapter.activeInstance(WORKSPACE))
                .contains(new SourceInstance(IntegrationKind.GITHUB, "https://ghe.example.org"));
        assertThat(adapter.appInstallationId(WORKSPACE)).isEmpty();
    }

    @Test
    void theIdentityProviderIsTheOneOfTheActiveKindAndServer() {
        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB));
        when(identityProviders.findId(IdentityProviderType.GITLAB, SELF_HOSTED_GITLAB))
                .thenReturn(Optional.of(9L));

        assertThat(adapter.activeIdentityProviderId(WORKSPACE)).contains(9L);
    }

    @Test
    void aGitHubAppNeedsNoSyncCredential() {
        active(gitHubApp(1L, 7L));

        assertThat(adapter.syncCredential(WORKSPACE)).isInstanceOf(SyncCredential.NotNeeded.class);
        verify(sources, never()).hasToken(anyLong(), any());
    }

    @Test
    void shouldSayWhenOnlyTheActiveSourceConnectionWasMade() {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());
        assertThat(adapter.activeCreatedAt(WORKSPACE)).isEmpty();

        active(gitHubApp(1L, 7L));
        var made = Instant.parse("2026-03-01T00:00:00Z");
        when(connections.findCreatedAt(1L, WORKSPACE)).thenReturn(Optional.of(made));
        assertThat(adapter.activeCreatedAt(WORKSPACE)).contains(made);
    }

    @Test
    void aGitHubConnectionWithoutATokenIsMissing() {
        active(gitHubToken(1L, "https://github.com"));

        assertThat(adapter.syncCredential(WORKSPACE)).isEqualTo(new SyncCredential.Missing(IntegrationKind.GITHUB));
    }

    @Test
    void aGitLabTokenIsPresent() {
        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB));
        when(sources.hasToken(WORKSPACE, IntegrationKind.GITLAB)).thenReturn(true);

        assertThat(adapter.syncCredential(WORKSPACE)).isInstanceOf(SyncCredential.Present.class);
    }

    @Test
    void aGitLabConnectionWithoutATokenIsMissing() {
        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB));

        assertThat(adapter.syncCredential(WORKSPACE)).isEqualTo(new SyncCredential.Missing(IntegrationKind.GITLAB));
    }

    @Test
    void anUnreadableTokenNamesItsConnection() {
        active(gitLab(42L, 3L, SELF_HOSTED_GITLAB));
        when(sources.hasToken(WORKSPACE, IntegrationKind.GITLAB))
                .thenThrow(new CredentialUnreadableException(42L, IntegrationKind.GITLAB, new IllegalStateException()));

        assertThat(adapter.syncCredential(WORKSPACE))
                .isEqualTo(new SyncCredential.Unreadable(42L, IntegrationKind.GITLAB));
    }

    @Test
    void aWorkspaceWithoutASourceNamesNothing() {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());

        assertThat(adapter.activeKind(WORKSPACE)).isEmpty();
        assertThat(adapter.activeInstance(WORKSPACE)).isEmpty();
        assertThat(adapter.activeIdentityProviderId(WORKSPACE)).isEmpty();
        assertThat(adapter.syncPause(WORKSPACE)).isEmpty();
        assertThat(adapter.syncCredential(WORKSPACE)).isInstanceOf(SyncCredential.NotNeeded.class);
        verifyNoInteractions(identityProviders);
    }

    @Test
    void anActiveGitLabConnectionSyncsMembers() {
        when(connectionQueries.findByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(view(IntegrationKind.GITLAB, ConnectionState.ACTIVE)));

        assertThat(adapter.syncsMembers(WORKSPACE)).isTrue();
    }

    @Test
    void anUninstalledSourceAndAnActiveSlackConnectionSyncNoMembers() {
        when(connectionQueries.findByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(
                        view(IntegrationKind.GITHUB, ConnectionState.DISCONNECTED),
                        view(IntegrationKind.SLACK, ConnectionState.ACTIVE)));

        assertThat(adapter.syncsMembers(WORKSPACE)).isFalse();
    }

    private void active(ActiveConnection source) {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(source));
    }

    private static ConnectionView view(IntegrationKind kind, ConnectionState state) {
        return new ConnectionView(1L, kind, state, null, null);
    }
}
