package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.BindingGenerations;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The authorization generation, for a caller that stores it and compares it later. {@link ConnectionLocks} compares a
 * fencing token instead, which also changes when only the credential does.
 */
@Component
@RequiredArgsConstructor
public class ConnectionAuthorizations implements BindingGenerations {
    private final ConnectionRepository connections;

    /** The workspace lock excludes a new connection until the status change commits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void end(long workspaceId, IntegrationKind kind) {
        connections.endAuthorization(workspaceId, kind.name());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Hold<ActiveBinding> holdActive(long workspaceId, long connectionId) {
        return Hold.skipped(
                connections
                        .tryShareAuthorization(workspaceId, connectionId)
                        .map(row -> new ActiveBinding(row.getTeamId(), row.getGeneration())),
                () -> connections.hasActiveAuthorization(workspaceId, connectionId));
    }
}
