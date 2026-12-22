package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.InstallationCredential;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials.BearerConnection;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SourceCredentialReaderTest extends BaseUnitTest {
    private final ConnectionService connections = mock(ConnectionService.class);
    private final CredentialReader credentials = mock(CredentialReader.class);
    private final ConnectionRepository repository = mock(ConnectionRepository.class);
    private final WorkspaceSummaryQuery workspaces = WorkspaceSummaryFixtures.active(17L);
    private final SourceCredentialReader reader =
            new SourceCredentialReader(connections, repository, credentials, workspaces);

    private Connection active(IntegrationKind kind, ConnectionConfig config) {
        var connection = new Connection(17L, kind, "instance", config);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        when(connections.findActive(17L, kind)).thenReturn(Optional.of(connection));
        return connection;
    }

    @Test
    void shouldReturnTheInstallationWithoutReadingItsStoredCredential() {
        active(IntegrationKind.GITHUB, new ConnectionConfig.GitHubAppConfig(100L, "acme", null, Set.of()));

        assertThat(reader.gitHubCredential(17L, 42L)).contains(new InstallationCredential(100L, "42"));
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldReturnEmptyWhenThePatHasNoStoredCredential() {
        active(IntegrationKind.GITHUB, new ConnectionConfig.GitHubPatConfig(null, null, Set.of()));

        assertThat(reader.gitHubCredential(17L, 42L)).isEmpty();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldRefuseTheDestinationBeforeReadingTheCredential() {
        active(IntegrationKind.GITHUB, new ConnectionConfig.GitHubPatConfig(null, null, Set.of()));

        assertThat(reader.findActiveBearerConnection(17L, IntegrationKind.GITHUB, origin -> null))
                .isEmpty();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldReadTheTokenAndDestinationFromOneConnection() {
        String url = "https://gitlab.example.test/";
        var connection =
                active(IntegrationKind.GITLAB, new ConnectionConfig.GitLabConfig(url, 41L, null, Set.of(), null));
        var token = new BearerToken("synthetic-credential", null);
        when(credentials.credentialsOf(connection)).thenReturn(Optional.of(token));

        var result = reader.findActiveBearerConnection(17L, IntegrationKind.GITLAB, server -> server);

        assertThat(result).contains(new BearerConnection(url, token));
        assertThat(result.orElseThrow().toString()).doesNotContain(token.token());
        verify(connections).findActive(17L, IntegrationKind.GITLAB);
        verify(credentials).credentialsOf(connection);
    }

    @Test
    void shouldRefuseBothTokenReadsBeforeDecryptingWhenTwoConnectionsAreActive() {
        when(repository.findByWorkspaceIdAndStateAndKindIn(
                        17L, IntegrationState.ACTIVE, SourceConnectionReader.SOURCE_KINDS))
                .thenReturn(List.of(mock(Connection.class), mock(Connection.class)));

        assertThatIllegalStateException().isThrownBy(() -> reader.withToken(17L));
        assertThatIllegalStateException().isThrownBy(() -> reader.withReadOnlyToken(17L));
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldAcceptAGrantOnlyWhileTheConnectionStillHasIt() {
        var connection = mock(Connection.class);
        when(repository.findByWorkspaceIdAndStateAndKindIn(
                        17L, IntegrationState.ACTIVE, SourceConnectionReader.SOURCE_KINDS))
                .thenReturn(List.of(connection));
        var read = new ConnectionGrant(7L, IntegrationKind.GITHUB, 2L, 3L);

        when(connection.grant()).thenReturn(read);
        assertThat(reader.isCurrent(17L, read)).isTrue();

        when(connection.grant()).thenReturn(new ConnectionGrant(7L, IntegrationKind.GITHUB, 2L, 4L));
        assertThat(reader.isCurrent(17L, read)).isFalse();

        when(connection.grant()).thenReturn(new ConnectionGrant(7L, IntegrationKind.GITHUB, 3L, 3L));
        assertThat(reader.isCurrent(17L, read)).isFalse();
    }

    @Test
    void shouldGiveNoCredentialForAnActiveConnectionOfAWorkspaceThatIsNotActive() {
        when(repository.findByWorkspaceIdAndStateAndKindIn(
                        17L, IntegrationState.ACTIVE, SourceConnectionReader.SOURCE_KINDS))
                .thenReturn(List.of(mock(Connection.class)));
        when(workspaces.findState(17L)).thenReturn(Optional.of(new WorkspaceState(17L, "acme", "SUSPENDED", false)));

        assertThat(reader.withToken(17L)).isEmpty();
        assertThat(reader.withReadOnlyToken(17L)).isEmpty();
        verifyNoInteractions(credentials);
    }
}
