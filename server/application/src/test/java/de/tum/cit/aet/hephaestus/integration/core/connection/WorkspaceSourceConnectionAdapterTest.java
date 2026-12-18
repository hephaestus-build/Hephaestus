package de.tum.cit.aet.hephaestus.integration.core.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.integration.core.events.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.integration.core.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSourceConnection.SourceInstance;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSourceConnection.SyncCredential;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceSourceConnectionAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE = 5L;

    @Mock
    private ConnectionService connections;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private ConnectionQueries connectionQueries;

    private WorkspaceSourceConnectionAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new WorkspaceSourceConnectionAdapter(connections, identityProviders, connectionQueries);
    }

    @Test
    void aRevokedGitLabCredentialIsRefused() {
        Connection revoked = mock(Connection.class);
        when(revoked.getAttentionProblem()).thenReturn(Problem.CREDENTIAL_REVOKED);
        when(connections.findActive(WORKSPACE, IntegrationKind.GITHUB)).thenReturn(Optional.empty());
        when(connections.findActive(WORKSPACE, IntegrationKind.GITLAB)).thenReturn(Optional.of(revoked));

        assertThat(adapter.credentialRefused(WORKSPACE)).isTrue();
    }

    @Test
    void anotherAttentionProblemIsNotARefusal() {
        Connection unhealthy = mock(Connection.class);
        when(unhealthy.getAttentionProblem()).thenReturn(null);
        when(connections.findActive(WORKSPACE, IntegrationKind.GITHUB)).thenReturn(Optional.of(unhealthy));
        when(connections.findActive(WORKSPACE, IntegrationKind.GITLAB)).thenReturn(Optional.empty());

        assertThat(adapter.credentialRefused(WORKSPACE)).isFalse();
    }

    @Test
    void aGitHubAppWithoutServerUrlIsOnGitHubCom() {
        when(connections.findActiveProviderKind(WORKSPACE)).thenReturn(Optional.of(IntegrationKind.GITHUB));
        when(connections.findActiveGitHubAppConfig(WORKSPACE))
                .thenReturn(Optional.of(new GitHubAppConfig(7L, 1L, "org", null, Set.of())));

        assertThat(adapter.activeInstance(WORKSPACE))
                .contains(new SourceInstance(IntegrationKind.GITHUB, "https://github.com"));
        assertThat(adapter.appInstallationId(WORKSPACE)).contains(7L);
    }

    @Test
    void aSelfHostedGitLabKeepsItsServerUrl() {
        GitLabConfig config = mock(GitLabConfig.class);
        when(config.serverUrl()).thenReturn("https://gitlab.example.org");
        when(connections.findActiveProviderKind(WORKSPACE)).thenReturn(Optional.of(IntegrationKind.GITLAB));
        when(connections.findActiveGitLabConfig(WORKSPACE)).thenReturn(Optional.of(config));

        assertThat(adapter.activeInstance(WORKSPACE))
                .contains(new SourceInstance(IntegrationKind.GITLAB, "https://gitlab.example.org"));
    }

    @Test
    void aGitHubAppNeedsNoSyncCredential() {
        when(connections.findActiveProviderKind(WORKSPACE)).thenReturn(Optional.of(IntegrationKind.GITHUB));
        when(connections.findActiveGitHubPatConfig(WORKSPACE)).thenReturn(Optional.empty());

        assertThat(adapter.syncCredential(WORKSPACE)).isInstanceOf(SyncCredential.NotNeeded.class);
    }

    @Test
    void aGitHubPatWithABlankTokenIsMissing() {
        when(connections.findActiveProviderKind(WORKSPACE)).thenReturn(Optional.of(IntegrationKind.GITHUB));
        when(connections.findActiveGitHubPatConfig(WORKSPACE))
                .thenReturn(Optional.of(new GitHubPatConfig("org", null, Set.of())));
        when(connections.findActiveBearerToken(WORKSPACE, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(new BearerToken(" ", null)));

        assertThat(adapter.syncCredential(WORKSPACE)).isEqualTo(new SyncCredential.Missing(IntegrationKind.GITHUB));
    }

    @Test
    void aGitLabTokenIsPresent() {
        when(connections.findActiveProviderKind(WORKSPACE)).thenReturn(Optional.of(IntegrationKind.GITLAB));
        when(connections.findActiveBearerToken(WORKSPACE, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(new BearerToken("glpat-x", null)));

        assertThat(adapter.syncCredential(WORKSPACE)).isInstanceOf(SyncCredential.Present.class);
    }

    @Test
    void anUnreadableTokenNamesItsConnection() {
        when(connections.findActiveProviderKind(WORKSPACE)).thenReturn(Optional.of(IntegrationKind.GITLAB));
        when(connections.findActiveBearerToken(WORKSPACE, IntegrationKind.GITLAB))
                .thenThrow(new CredentialUnreadableException(42L, IntegrationKind.GITLAB, new IllegalStateException()));

        assertThat(adapter.syncCredential(WORKSPACE))
                .isEqualTo(new SyncCredential.Unreadable(42L, IntegrationKind.GITLAB));
    }

    @Test
    void noActiveSourceNeedsNoSyncCredential() {
        when(connections.findActiveProviderKind(WORKSPACE)).thenReturn(Optional.empty());

        assertThat(adapter.syncCredential(WORKSPACE)).isInstanceOf(SyncCredential.NotNeeded.class);
        assertThat(adapter.activeInstance(WORKSPACE)).isEmpty();
    }

    @Test
    void aSuspendedGitLabConnectionStillSyncsMembers() {
        when(connectionQueries.findByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(view(IntegrationKind.GITLAB, IntegrationState.SUSPENDED)));

        assertThat(adapter.syncsMembers(WORKSPACE)).isTrue();
    }

    @Test
    void anUninstalledSourceAndAnActiveSlackConnectionSyncNoMembers() {
        when(connectionQueries.findByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(
                        view(IntegrationKind.GITHUB, IntegrationState.UNINSTALLED),
                        view(IntegrationKind.SLACK, IntegrationState.ACTIVE)));

        assertThat(adapter.syncsMembers(WORKSPACE)).isFalse();
    }

    private static ConnectionView view(IntegrationKind kind, IntegrationState state) {
        return new ConnectionView(1L, kind, state, mock(ConnectionConfig.class), null, null);
    }
}
