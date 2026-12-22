package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.HeldConnection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ConnectionGrantLocks implements ConnectionGrants {
    private final ConnectionRepository connections;
    private final WorkspaceLocks workspaces;

    @Override
    public Optional<HeldConnection> hold(long workspaceId, ConnectionGrant grant) {
        shareWorkspace(workspaceId);
        return connections
                .lockGrant(
                        workspaceId,
                        grant.connectionId(),
                        grant.kind().name(),
                        grant.lifecycleGeneration(),
                        grant.credentialGeneration())
                .map(version -> new HeldConnection(grant, version));
    }

    @Override
    public boolean share(long workspaceId, ConnectionGrant grant) {
        shareWorkspace(workspaceId);
        return connections
                .shareGrant(
                        workspaceId,
                        grant.connectionId(),
                        grant.kind().name(),
                        grant.lifecycleGeneration(),
                        grant.credentialGeneration())
                .isPresent();
    }

    @Override
    public Optional<HeldConnection> holdActive(long workspaceId, IntegrationKind kind) {
        shareWorkspace(workspaceId);
        return connections
                .lockActiveGrant(workspaceId, kind.name())
                .map(row -> new HeldConnection(
                        new ConnectionGrant(
                                row.getId(), kind, row.getLifecycleGeneration(), row.getCredentialsGeneration()),
                        row.getVersion()));
    }

    /**
     * Each way to end a connection locks the workspace row first, so a caller that locked only the connection could
     * deadlock with it. A suspended workspace keeps its grants, so the status decides nothing here.
     */
    private void shareWorkspace(long workspaceId) {
        var _ = workspaces.holdActive(workspaceId);
    }
}
