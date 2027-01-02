package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import java.util.List;
import java.util.Set;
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
        var settings = mock(ConnectionSettingsType.class);
        when(settings.kind()).thenReturn(kind);
        var query = new ConnectionQuery(rows, new IntegrationCatalog(List.of(), List.of(settings)));
        var row = new ConnectionRepository.WorkspaceConfigRow(11L, WORKSPACE, kind, null, config());
        when(rows.findActiveWorkspaceConfigs(List.of(WORKSPACE), Set.of(kind))).thenReturn(List.of(row));

        assertThat(query.activeSources(WORKSPACE)).singleElement().satisfies(source -> {
            assertThat(source.connectionId()).isEqualTo(11L);
            assertThat(source.origin()).isEqualTo(origin());
            assertThat(source.type()).isEqualTo(kind.providerType());
        });
    }
}
