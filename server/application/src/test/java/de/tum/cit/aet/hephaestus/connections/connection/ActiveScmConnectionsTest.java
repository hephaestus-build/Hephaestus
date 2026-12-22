package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.spi.ActiveScmCredentials;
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
}
