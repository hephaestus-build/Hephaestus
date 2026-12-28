package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.EndedConnection;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.EndedConnections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ConnectionQuery implements EndedConnections, SyncConnections, IdentityProviderLookup.WorkspaceSources {
    private final ConnectionRepository connections;

    @Override
    public boolean hasActiveSourceInstance(long workspaceId, IdentityProviderType type, String origin) {
        var kind = IntegrationKind.of(type);
        if (kind == null) return false;
        return connections.findStored(workspaceId, kind, ConnectionState.ACTIVE).stream()
                .anyMatch(connection -> connection.config().sourceOrigin(kind).equals(Optional.of(origin)));
    }

    @Override
    public Set<IntegrationKind> recordedKinds(long workspaceId) {
        return connections.findViewsByWorkspaceId(workspaceId).stream()
                .map(view -> view.kind()).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Optional<Source> findForSync(long workspaceId, long connectionId) {
        return connections.findSyncSource(workspaceId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Source> holdForSync(long workspaceId, long connectionId) {
        // A managed entity can predate the wait for the lock. Read the columns again once we hold it.
        return connections
                .findAndLockLifecycleConnection(connectionId, workspaceId)
                .flatMap(id -> connections.findSyncSource(workspaceId, id));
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
