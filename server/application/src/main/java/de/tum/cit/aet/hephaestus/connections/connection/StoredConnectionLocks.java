package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class StoredConnectionLocks implements ConnectionLocks {
    private final ConnectionRepository connections;
    private final WorkspaceLocks workspaces;

    @Override
    public Optional<LockedConnection> hold(long workspaceId, ConnectionFencingToken fencingToken) {
        shareWorkspace(workspaceId);
        return connections
                .lockGrant(
                        workspaceId,
                        fencingToken.connectionId(),
                        fencingToken.kind().name(),
                        fencingToken.lifecycleGeneration(),
                        fencingToken.credentialGeneration())
                .map(version -> new LockedConnection(fencingToken, version));
    }

    @Override
    public boolean share(long workspaceId, ConnectionFencingToken fencingToken) {
        return workspaces.holdActive(workspaceId)
                && connections
                        .shareGrant(
                                workspaceId,
                                fencingToken.connectionId(),
                                fencingToken.kind().name(),
                                fencingToken.lifecycleGeneration(),
                                fencingToken.credentialGeneration())
                        .isPresent();
    }

    @Override
    public boolean tryShare(long workspaceId, ConnectionFencingToken fencingToken) {
        return workspaces.tryHold(workspaceId) == WorkspaceLocks.Hold.ACTIVE
                && connections
                        .tryShareGrant(
                                workspaceId,
                                fencingToken.connectionId(),
                                fencingToken.kind().name(),
                                fencingToken.lifecycleGeneration(),
                                fencingToken.credentialGeneration())
                        .isPresent();
    }

    @Override
    public boolean shareActive(long workspaceId, long connectionId) {
        return connections.shareActive(workspaceId, connectionId).isPresent();
    }

    @Override
    public boolean shareStored(long workspaceId, IntegrationKind kind, String providerAccountId) {
        shareWorkspace(workspaceId);
        return connections.shareStored(workspaceId, kind, providerAccountId).isPresent();
    }

    @Override
    public Optional<LockedConnection> holdActive(long workspaceId, IntegrationKind kind) {
        shareWorkspace(workspaceId);
        return connections
                .lockActiveGrant(workspaceId, kind.name())
                .map(row -> new LockedConnection(
                        new ConnectionFencingToken(
                                row.getId(), kind, row.getLifecycleGeneration(), row.getCredentialsGeneration()),
                        row.getVersion()));
    }

    /**
     * Each way to end a connection locks the workspace row first, so a caller that locked only the connection could
     * deadlock with it. A suspended workspace keeps its grants, so its status decides only about new data.
     */
    private void shareWorkspace(long workspaceId) {
        var _ = workspaces.holdActive(workspaceId);
    }
}
