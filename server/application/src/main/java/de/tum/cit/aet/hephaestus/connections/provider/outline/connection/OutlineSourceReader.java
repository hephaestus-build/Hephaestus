package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSource;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSources;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class OutlineSourceReader implements OutlineSources {
    private final StoredConnectionQuery connections;

    @Override
    public List<OutlineSource> findActive(long workspaceId) {
        return sources(connections.findActive(workspaceId, IntegrationKind.OUTLINE).stream())
                .toList();
    }

    @Override
    public Optional<OutlineSource> find(long workspaceId, long connectionId) {
        return sources(connections.findAll(workspaceId, IntegrationKind.OUTLINE).stream())
                .filter(source -> source.connectionId() == connectionId)
                .findFirst();
    }

    @Override
    public List<OutlineSource> findAt(Collection<String> origins) {
        return sources(connections.findAt(IntegrationKind.OUTLINE, origins).stream())
                .toList();
    }

    private static Stream<OutlineSource> sources(Stream<StoredConnection> connections) {
        return connections
                .filter(connection -> connection.config() instanceof OutlineConfig)
                .map(connection -> new OutlineSource(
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
