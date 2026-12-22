package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Optional;

/**
 * Lets a caller write only while its connection stays as it is. Both methods wait for the row of the connection, compare
 * what is stored then, and hold the row until the caller's transaction ends. They need that transaction.
 *
 * <p>They lock no workspace. A caller that also locks the workspace row takes that lock first.
 */
public interface ConnectionGrants {
    /** Empty when the grant ended, also when the workspace is connected again, or when it is of another workspace. */
    Optional<HeldConnection> hold(long workspaceId, ConnectionGrant grant);

    /**
     * For a caller that read nothing before: the newest active connection of the kind. Empty when there is none, or when
     * that connection ended during the wait.
     */
    Optional<HeldConnection> holdActive(long workspaceId, IntegrationKind kind);
}
