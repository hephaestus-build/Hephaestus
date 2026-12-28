package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.connections.connection.DocumentServer;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentHistory;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class OutlineSourceReader implements DocumentServers, DocumentHistory {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    private final StoredConnectionQuery connections;

    @Override
    public List<DocumentServer> findActive(long workspaceId) {
        return sources(connections.findActive(workspaceId, IntegrationKind.OUTLINE).stream())
                .toList();
    }

    @Override
    public Optional<DocumentServer> findActive(long workspaceId, long connectionId) {
        return find(workspaceId, connectionId).filter(DocumentServer::active);
    }

    @Override
    public Optional<DocumentServer> find(long workspaceId, long connectionId) {
        return sources(connections.findAll(workspaceId, IntegrationKind.OUTLINE).stream())
                .filter(source -> source.connectionId() == connectionId)
                .findFirst();
    }

    @Override
    public List<DocumentServer> findAt(Collection<String> origins) {
        return sources(connections.findAt(IntegrationKind.OUTLINE, origins).stream())
                .toList();
    }

    private static Stream<DocumentServer> sources(Stream<StoredConnection> connections) {
        return connections
                .filter(connection -> connection.config() instanceof OutlineConfig)
                .map(connection -> new DocumentServer(
                        connection.id(),
                        connection.workspaceId(),
                        connection.active(),
                        connection.config().configuredUrl(),
                        connection
                                .config()
                                .sourceOrigin(IntegrationKind.OUTLINE)
                                .orElse(null),
                        connection.config().providerAccountId()));
    }
}
