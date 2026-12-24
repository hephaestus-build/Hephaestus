package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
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
        var connection = new Connection(WORKSPACE, manifest().kind(), configuration);
        ReflectionTestUtils.setField(connection, "id", id);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connection;
    }

    @Test
    void shouldRecognizeOnlyTheConfiguredOriginOfTheActiveSource() {
        var kind = manifest().kind();
        var rows = mock(ConnectionRepository.class);
        var query = new ConnectionQuery(rows, mock(WorkspaceSummaryQuery.class));
        var row = new StoredConnection(WORKSPACE, activeConnection(11L).fencingToken(), true, config(), true, null);
        when(rows.findStored(WORKSPACE, kind, ConnectionState.ACTIVE)).thenReturn(List.of(row));

        // The two enums name each integration alike.
        var type = IdentityProviderType.valueOf(kind.name());
        assertThat(query.hasActiveSourceInstance(WORKSPACE, type, origin())).isTrue();
        assertThat(query.hasActiveSourceInstance(WORKSPACE, type, "https://other.example"))
                .isFalse();
        assertThat(query.hasActiveSourceInstance(WORKSPACE, IdentityProviderType.OIDC, origin()))
                .isFalse();
    }
}
