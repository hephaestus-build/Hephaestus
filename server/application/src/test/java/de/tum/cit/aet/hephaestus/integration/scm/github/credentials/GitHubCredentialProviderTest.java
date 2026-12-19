package de.tum.cit.aet.hephaestus.integration.scm.github.credentials;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.InstallationCredential;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.CredentialReaders;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

class GitHubCredentialProviderTest extends BaseUnitTest {

    @Mock
    private ConnectionService connectionService;

    @Mock
    private GitHubAppTokenService appTokenService;

    private CredentialBundleConverter converter;
    private GitHubCredentialProvider provider;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        converter = new CredentialBundleConverter("0123456789abcdef0123456789abcdef");
        lenient().when(appTokenService.getConfiguredAppId()).thenReturn(42L);
        provider =
                new GitHubCredentialProvider(connectionService, CredentialReaders.forTests(converter), appTokenService);
    }

    @Test
    void patConnection_decryptsToken() {
        long workspaceId = 17L;
        Workspace ws = new Workspace();
        ws.setId(workspaceId);
        Connection connection = new Connection(
                ws,
                IntegrationKind.GITHUB,
                "pat",
                new ConnectionConfig.GitHubPatConfig(/* orgLogin */ "acme", null, Set.of()));
        connection.setCredentials(new BearerToken("ghp_secretToken", null), converter);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        when(connectionService.findActive(workspaceId, IntegrationKind.GITHUB)).thenReturn(Optional.of(connection));

        Optional<CredentialBundle> resolved =
                provider.resolve(new IntegrationRef(IntegrationKind.GITHUB, workspaceId, "pat"));

        assertThat(resolved).contains(new BearerToken("ghp_secretToken", null));
    }

    @Test
    void appConnection_surfacesInstallationCredentialBundle() {
        long workspaceId = 17L;
        Workspace ws = new Workspace();
        Connection connection = new Connection(
                ws, IntegrationKind.GITHUB, "100", new ConnectionConfig.GitHubAppConfig(100L, "acme", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        when(connectionService.findActive(workspaceId, IntegrationKind.GITHUB)).thenReturn(Optional.of(connection));

        Optional<CredentialBundle> resolved =
                provider.resolve(new IntegrationRef(IntegrationKind.GITHUB, workspaceId, "100"));

        assertThat(resolved).hasValueSatisfying(bundle -> {
            assertThat(bundle).isInstanceOf(InstallationCredential.class);
            InstallationCredential gh = (InstallationCredential) bundle;
            assertThat(gh.installationId()).isEqualTo(100L);
        });
    }

    @Test
    void patConnection_noBlob_returnsEmpty() {
        long workspaceId = 17L;
        Workspace ws = new Workspace();
        Connection connection = new Connection(
                ws, IntegrationKind.GITHUB, "pat", new ConnectionConfig.GitHubPatConfig(null, null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        when(connectionService.findActive(workspaceId, IntegrationKind.GITHUB)).thenReturn(Optional.of(connection));

        assertThat(provider.resolve(new IntegrationRef(IntegrationKind.GITHUB, workspaceId, "pat")))
                .isEmpty();
    }
}
