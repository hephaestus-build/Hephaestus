package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** A connected source still has to prove its exact workspace and origin. */
abstract class ConnectedManifestContractTest extends IntegrationManifestContractTest {
    static final long WORKSPACE = 7L;
    static final long SOURCE = 23L;

    abstract ConnectionConfig config();

    abstract String origin();

    public Connection activeConnection(long id) {
        return activeConnection(id, config());
    }

    Connection activeConnection(long id, ConnectionConfig configuration) {
        var connection =
                new Connection(TestEntities.workspace(WORKSPACE), manifest().kind(), "T1", configuration);
        ReflectionTestUtils.setField(connection, "id", id);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connection;
    }

    @Test
    void shouldRecognizeOnlyTheConfiguredOriginOfTheActiveSource() {
        var kind = manifest().kind();
        var rows = mock(ConnectionRepository.class);
        var query = new ConnectionQuery(rows, mock());
        var row = new ConnectionRepository.WorkspaceConfigRow(WORKSPACE, kind, config());
        when(rows.findActiveWorkspaceConfigs(List.of(WORKSPACE))).thenReturn(List.of(row));

        assertThat(query.hasActiveSourceInstance(WORKSPACE, kind, origin())).isTrue();
        assertThat(query.hasActiveSourceInstance(WORKSPACE, kind, "https://other.example"))
                .isFalse();
    }
}
