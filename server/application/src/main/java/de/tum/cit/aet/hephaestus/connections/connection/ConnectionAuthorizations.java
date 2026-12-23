package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.BindingGenerations;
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
class ConnectionAuthorizations implements BindingGenerations {
    private final ConnectionRepository connections;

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
