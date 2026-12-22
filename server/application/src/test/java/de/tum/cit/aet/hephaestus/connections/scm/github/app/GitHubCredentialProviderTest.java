package de.tum.cit.aet.hephaestus.connections.scm.github.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.InstallationCredential;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubCredentialProviderTest extends BaseUnitTest {
    private static final IntegrationRef GITHUB = new IntegrationRef(IntegrationKind.GITHUB, 17L, "100", 1L);

    @Mock
    private ConnectionService connections;

    @Mock
    private CredentialReader credentials;

    @Mock
    private GitHubAppTokenService appTokenService;

    private GitHubCredentialProvider provider;

    @BeforeEach
    void setUp() {
        lenient().when(appTokenService.appId()).thenReturn(42L);
        provider = new GitHubCredentialProvider(connections, credentials, appTokenService);
    }

    private Connection active(ConnectionConfig config) {
        var connection = new Connection(17L, IntegrationKind.GITHUB, "instance", config);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        when(connections.findActive(17L, IntegrationKind.GITHUB)).thenReturn(Optional.of(connection));
        return connection;
    }

    @Test
    void shouldNameTheInstallationWithoutReadingItsStoredCredential() {
        active(new GitHubAppConfig(100L, "acme", null));

        assertThat(provider.resolve(GITHUB)).contains(new InstallationCredential(100L, "42"));
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldReadNoCredentialForATokenConnectionThatStoresNone() {
        active(new GitHubPatConfig(null, null));

        assertThat(provider.resolve(GITHUB)).isEmpty();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldNotResolveAnotherProvider() {
        assertThat(provider.resolve(new IntegrationRef(IntegrationKind.GITLAB, 17L, null, 1L)))
                .isEmpty();
        verifyNoInteractions(connections, credentials);
    }
}
