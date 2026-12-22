package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Optional;

/**
 * Lets a caller write only while its connection stays as it is. Both methods share the row of the workspace, wait for the
 * row of the connection, compare what is stored then, and hold both rows until the caller's transaction ends. They need
 * that transaction.
 *
 * <p>A caller that changes the row of the workspace locks it for the change before it calls. Two callers that share the
 * row and then change it would deadlock.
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
