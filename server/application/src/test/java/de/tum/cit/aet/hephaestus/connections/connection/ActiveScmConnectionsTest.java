package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ActiveScm;
import de.tum.cit.aet.hephaestus.connections.api.ActiveScmCredentials;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider.ScmConnection;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ActiveScmConnectionsTest extends BaseUnitTest {
    @Test
    void shouldRejectBothTokenReadsBeforeDecryptingWhenTwoConnectionsAreActive() {
        var connections = mock(ConnectionRepository.class);
        var reader = mock(CredentialReader.class);
        ActiveScmCredentials credentials =
                new ActiveScmConnections(connections, reader, mock(WorkspaceSummaryQuery.class));
        when(connections.findByWorkspaceIdAndStateAndKindIn(
                        42L, IntegrationState.ACTIVE, ActiveScmConnections.SCM_KINDS))
                .thenReturn(List.of(mock(Connection.class), mock(Connection.class)));

        assertThatIllegalStateException().isThrownBy(() -> credentials.withToken(42L));
        assertThatIllegalStateException().isThrownBy(() -> credentials.withReadOnlyToken(42L));
        verifyNoInteractions(reader);
    }

    @Test
    void shouldAcceptACredentialOnlyWhileTheConnectionStillHasTheGrantItWasReadWith() {
        var connections = mock(ConnectionRepository.class);
        var connection = mock(Connection.class);
        ActiveScmCredentials credentials = new ActiveScmConnections(
                connections, mock(CredentialReader.class), WorkspaceSummaryFixtures.active(42L));
        when(connections.findByWorkspaceIdAndStateAndKindIn(
                        42L, IntegrationState.ACTIVE, ActiveScmConnections.SCM_KINDS))
                .thenReturn(List.of(connection));
        var read = new ActiveScm(new ConnectionGrant(7L, IntegrationKind.GITHUB, 2L, 3L), ScmConnection.NONE, null);

        when(connection.grant()).thenReturn(read.grant());
        assertThat(credentials.isCurrent(42L, read)).isTrue();

        when(connection.grant()).thenReturn(new ConnectionGrant(7L, IntegrationKind.GITHUB, 2L, 4L));
        assertThat(credentials.isCurrent(42L, read)).isFalse();

        when(connection.grant()).thenReturn(new ConnectionGrant(7L, IntegrationKind.GITHUB, 3L, 3L));
        assertThat(credentials.isCurrent(42L, read)).isFalse();
    }

    @Test
    void shouldGiveNoCredentialForAnActiveConnectionOfAWorkspaceThatIsNotActive() {
        var connections = mock(ConnectionRepository.class);
        var connection = mock(Connection.class);
        var reader = mock(CredentialReader.class);
        var workspaces = mock(WorkspaceSummaryQuery.class);
        var scm = new ActiveScmConnections(connections, reader, workspaces);
        when(connections.findByWorkspaceIdAndStateAndKindIn(
                        42L, IntegrationState.ACTIVE, ActiveScmConnections.SCM_KINDS))
                .thenReturn(List.of(connection));
        when(workspaces.findState(42L)).thenReturn(Optional.of(new WorkspaceState(42L, "acme", "SUSPENDED", false)));
        when(connection.getKind()).thenReturn(IntegrationKind.GITHUB);

        assertThat(scm.withToken(42L)).isEmpty();
        assertThat(scm.withReadOnlyToken(42L)).isEmpty();
        assertThat(scm.kind(42L)).contains(IntegrationKind.GITHUB);
        verifyNoInteractions(reader);
    }
}
