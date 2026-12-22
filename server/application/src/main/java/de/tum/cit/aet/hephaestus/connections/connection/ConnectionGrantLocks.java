package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.HeldConnection;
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

    @Override
    public Optional<HeldConnection> hold(long workspaceId, ConnectionGrant grant) {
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
    public Optional<HeldConnection> holdActive(long workspaceId, IntegrationKind kind) {
        return connections
                .lockActiveGrant(workspaceId, kind.name())
                .map(row -> new HeldConnection(
                        new ConnectionGrant(
                                row.getId(), kind, row.getLifecycleGeneration(), row.getCredentialsGeneration()),
                        row.getVersion()));
    }
}
