package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
    private IntegrationAttention attention;

    @InjectMocks
    private GitLabCredentialHealth health;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReportWhetherTheTokenExpiresSoon(boolean expiring) {
        Connection connection = mock(Connection.class);
        when(connection.getId()).thenReturn(CONNECTION);
        when(connections.findActive(WORKSPACE, IntegrationKind.GITLAB)).thenReturn(Optional.of(connection));

        health.expiring(WORKSPACE, expiring);

        verify(attention).report(CONNECTION, WORKSPACE, Problem.CREDENTIAL_EXPIRING, !expiring);
    }

    @Test
    void shouldKeepARefusedTokenRefusedWhenItAlsoExpiresSoon() {
        Connection connection = mock(Connection.class);
        when(connection.getAttentionProblem()).thenReturn(Problem.CREDENTIAL_REVOKED);
        when(connections.findActive(WORKSPACE, IntegrationKind.GITLAB)).thenReturn(Optional.of(connection));

        health.expiring(WORKSPACE, true);

        verify(attention, never()).report(anyLong(), anyLong(), any(), anyBoolean());
    }
}
