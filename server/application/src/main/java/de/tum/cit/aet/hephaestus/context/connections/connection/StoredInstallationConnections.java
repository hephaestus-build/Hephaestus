package de.tum.cit.aet.hephaestus.context.connections.connection;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class StoredInstallationConnections implements InstallationConnections {
    private final InstallationConnectionRepository installations;
    private final ConnectionRepository connections;
    private final ConnectionLocks locks;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> selectionGeneration(long workspaceId, long connectionId) {
        return installations.selectionGeneration(workspaceId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ConnectionFencingToken> fenceActiveInstallation(
            long workspaceId, long connectionId, long installationId) {
        return installations
                .findActiveInstallationForUpdate(workspaceId, connectionId, installationId)
                .map(connection -> {
                    connection.selectionChanged();
                    return connection.fencingToken();
                });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean renameInstallation(
            long workspaceId, ConnectionFencingToken grant, long accountId, @Nullable String before, String path) {
        if (locks.hold(workspaceId, grant).isEmpty()) return false;
        Connection source = connections
                .findByIdAndWorkspaceId(grant.connectionId(), workspaceId)
                .orElseThrow();
        Connection.Root root = source.getRoot();
        if (root == null) return true;
        if (root.nativeId() != accountId || (before != null && !before.equalsIgnoreCase(root.path()))) return false;
        source.confirmRoot(new Connection.Root(root.nativeId(), root.type(), path, null));
        return true;
    }
}
