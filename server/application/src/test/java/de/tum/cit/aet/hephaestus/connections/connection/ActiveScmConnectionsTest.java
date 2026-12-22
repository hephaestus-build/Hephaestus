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
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ActiveScmConnectionsTest extends BaseUnitTest {
    @Test
    void shouldRejectBothTokenReadsBeforeDecryptingWhenTwoConnectionsAreActive() {
        var connections = mock(ConnectionRepository.class);
        var reader = mock(CredentialReader.class);
        ActiveScmCredentials credentials = new ActiveScmConnections(connections, reader);
        when(connections.findActiveForRequests(42L, ActiveScmConnections.SCM_KINDS))
                .thenReturn(List.of(mock(Connection.class), mock(Connection.class)));

        assertThatIllegalStateException().isThrownBy(() -> credentials.withToken(42L));
        assertThatIllegalStateException().isThrownBy(() -> credentials.withReadOnlyToken(42L));
        verifyNoInteractions(reader);
    }

    @Test
    void shouldAcceptACredentialOnlyWhileTheConnectionStillHasTheGrantItWasReadWith() {
        var connections = mock(ConnectionRepository.class);
        var connection = mock(Connection.class);
        ActiveScmCredentials credentials = new ActiveScmConnections(connections, mock(CredentialReader.class));
        when(connections.findActiveForRequests(42L, ActiveScmConnections.SCM_KINDS))
                .thenReturn(List.of(connection));
        var read = new ActiveScm(new ConnectionGrant(7L, IntegrationKind.GITHUB, 2L, 3L), ScmConnection.NONE, null);

        when(connection.grant()).thenReturn(read.grant());
        assertThat(credentials.isCurrent(42L, read)).isTrue();

        when(connection.grant()).thenReturn(new ConnectionGrant(7L, IntegrationKind.GITHUB, 2L, 4L));
        assertThat(credentials.isCurrent(42L, read)).isFalse();

        when(connection.grant()).thenReturn(new ConnectionGrant(7L, IntegrationKind.GITHUB, 3L, 3L));
        assertThat(credentials.isCurrent(42L, read)).isFalse();
    }
}
