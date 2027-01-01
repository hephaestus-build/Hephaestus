package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ConnectionQuery implements EndedConnections, SyncConnections, IdentityProviderLookup.WorkspaceSources {
    private final ConnectionRepository connections;
    private final IntegrationCatalog catalog;

    @Override
    public List<IdentityProviderLookup.WorkspaceSources.Source> activeSources(long workspaceId) {
        return connections.findActiveWorkspaceConfigs(List.of(workspaceId), catalog.readableKinds()).stream()
                .filter(row -> row.config().kind().equals(row.kind()))
                .flatMap(row -> {
                    var type = row.kind().providerType();
                    if (type == null) return Stream.empty();
                    return row
                            .config()
                            .sourceOrigin(row.kind())
                            .map(origin -> new IdentityProviderLookup.WorkspaceSources.Source(
                                    row.connectionId(),
                                    type,
                                    origin,
                                    row.config()
                                            .accountLink()
                                            .map(ConnectionConfig.AccountLink::teamId)
                                            .orElse("")))
                            .stream();
                })
                .toList();
    }

    @Override
    public Optional<SyncConnections.Source> findForSync(long workspaceId, long connectionId) {
        return connections.findSyncSource(workspaceId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SyncConnections.Source> holdForSync(long workspaceId, long connectionId) {
        // A managed entity can predate the wait for the lock. Read the columns again once we hold it.
        return connections
                .findAndLockLifecycleConnection(connectionId, workspaceId)
                .flatMap(id -> connections.findSyncSource(workspaceId, id))
                .filter(source -> catalog.connectableKinds().contains(source.kind()));
    }

    @Override
    public List<Active> findActive(Set<IntegrationKind> kinds) {
        return connections.findActiveSyncSources(kinds);
    }

    @Override
    public boolean hasProblem(long workspaceId, long connectionId) {
        return connections
                .findSummaryRow(workspaceId, connectionId)
                .filter(row -> row.problem() != null)
                .isPresent();
    }

    @Override
    public boolean providerSuspended(long workspaceId, long connectionId) {
        return connections.findActiveOrNamed(workspaceId, connectionId).stream()
                .anyMatch(row -> row.id() == connectionId
                        && row.reported().containsKey(ConnectionProblemType.PROVIDER_SUSPENDED));
    }

    @Override
    public Optional<EndedConnection> find(long workspaceId, long connectionId) {
        return connections.findEnded(workspaceId, connectionId);
    }
}
