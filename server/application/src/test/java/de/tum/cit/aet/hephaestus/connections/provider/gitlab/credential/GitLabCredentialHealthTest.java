package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;

@Tag("unit")
class GitLabCredentialHealthTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long CONNECTION = 5L;

    @Mock
    private ConnectionService connections;

    @Mock
    private ConnectionProblemRecorder recorder;

    @InjectMocks
    private GitLabCredentialHealth health;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReportWhetherTheTokenExpiresSoon(boolean expiring) {
        Connection connection = mock(Connection.class);
        when(connection.getId()).thenReturn(CONNECTION);
        when(connections.findActive(WORKSPACE, IntegrationKind.GITLAB)).thenReturn(Optional.of(connection));

        health.expiring(WORKSPACE, expiring);

        verify(recorder).report(CONNECTION, WORKSPACE, ConnectionProblemType.CREDENTIAL_EXPIRING, !expiring);
    }
}
