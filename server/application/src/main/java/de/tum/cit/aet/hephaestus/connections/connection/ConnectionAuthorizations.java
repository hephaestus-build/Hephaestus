package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The authorization generation of a connection, for a caller that stores the generation and compares it later. {@link
 * ConnectionLocks} compares a fencing token instead, which also changes when only the credential does.
 */
@Component
@RequiredArgsConstructor
public class ConnectionAuthorizations {

    private final ConnectionRepository connections;

    /**
     * Share-locks an active connection until the caller's transaction ends. It does not wait: {@link Hold.Busy} while a
     * writer holds the row.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Hold<Authorization> holdActive(long workspaceId, IntegrationKind kind, long connectionId) {
        return Hold.skipped(
                connections
                        .tryShareAuthorization(workspaceId, kind.name(), connectionId)
                        .map(row -> new Authorization(row.getProviderAccountId(), row.getGeneration())),
                () -> connections.existsByIdAndWorkspaceIdAndKindAndState(
                        connectionId, workspaceId, kind, ConnectionState.ACTIVE));
    }

    public record Authorization(String providerAccountId, long generation) {}
}
