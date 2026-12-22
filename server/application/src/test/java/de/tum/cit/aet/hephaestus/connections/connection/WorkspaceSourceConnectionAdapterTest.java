package de.tum.cit.aet.hephaestus.connections.connection;

import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection.SourceInstance;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection.SyncCredential;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class WorkspaceSourceConnectionAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE = 5L;
    private static final String SELF_HOSTED_GITLAB = "https://gitlab.example.org";

    private static final Health HEALTHY = new Health(false, false, null, false);

    @Mock
    private SourceConnections sources;

    @Mock
    private SourceCredentials credentials;

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private ConnectionQueries connectionQueries;

    private WorkspaceSourceConnectionAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new WorkspaceSourceConnectionAdapter(sources, credentials, identityProviders, connectionQueries);
    }

    @Test
    void onlyARefusedCredentialIsARefusal() {
        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB, new Health(true, false, null, false)));
        assertThat(adapter.credentialRefused(WORKSPACE)).isTrue();

        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB, new Health(false, true, false, true)));
        assertThat(adapter.credentialRefused(WORKSPACE)).isFalse();

        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB, HEALTHY));
        assertThat(adapter.credentialRefused(WORKSPACE)).isFalse();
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
        verifyNoInteractions(credentials);
    }

    @Test
    void aGitHubTokenThatIsBlankIsMissing() {
        active(gitHubToken(1L, "https://github.com"));
        when(credentials.findActiveBearerToken(WORKSPACE, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(new BearerToken(" ", null)));

        assertThat(adapter.syncCredential(WORKSPACE)).isEqualTo(new SyncCredential.Missing(IntegrationKind.GITHUB));
    }

    @Test
    void aGitLabTokenIsPresent() {
        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB));
        when(credentials.findActiveBearerToken(WORKSPACE, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(new BearerToken("glpat-x", null)));

        assertThat(adapter.syncCredential(WORKSPACE)).isInstanceOf(SyncCredential.Present.class);
    }

    @Test
    void aGitLabConnectionWithoutATokenIsMissing() {
        active(gitLab(1L, 3L, SELF_HOSTED_GITLAB));
        when(credentials.findActiveBearerToken(WORKSPACE, IntegrationKind.GITLAB))
                .thenReturn(Optional.empty());

        assertThat(adapter.syncCredential(WORKSPACE)).isEqualTo(new SyncCredential.Missing(IntegrationKind.GITLAB));
    }

    @Test
    void anUnreadableTokenNamesItsConnection() {
        active(gitLab(42L, 3L, SELF_HOSTED_GITLAB));
        when(credentials.findActiveBearerToken(WORKSPACE, IntegrationKind.GITLAB))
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
        assertThat(adapter.credentialRefused(WORKSPACE)).isFalse();
        assertThat(adapter.syncCredential(WORKSPACE)).isInstanceOf(SyncCredential.NotNeeded.class);
        verifyNoInteractions(identityProviders, credentials);
    }

    @Test
    void anActiveGitLabConnectionSyncsMembers() {
        when(connectionQueries.findByWorkspaceId(WORKSPACE))
                .thenReturn(List.of(view(IntegrationKind.GITLAB, IntegrationState.ACTIVE)));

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

    private void active(SourceConnection source) {
        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(source));
    }

    private static ConnectionView view(IntegrationKind kind, IntegrationState state) {
        ConnectionConfig config = switch (kind) {
            case GITHUB -> new GitHubAppConfig(7L, 1L, "org", null, Set.of());
            case GITLAB -> new GitLabConfig(SELF_HOSTED_GITLAB, 3L, null, Set.of(), null);
            case SLACK -> new SlackConfig("T1", "Team", null, Set.of());
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
        return new ConnectionView(1L, kind, state, config, null, null);
    }
}
