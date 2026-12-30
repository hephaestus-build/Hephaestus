package de.tum.cit.aet.hephaestus.connections.contract;

import java.util.Optional;

public interface RepositorySources {
    /**
     * The identity provider of the workspace's active repository source, once anything from that server was recorded.
     *
     * @throws IllegalStateException when the workspace has more than one active source connection
     */
    Optional<Long> providerId(long workspaceId);

    /** Requires an active workspace and access that the provider has not suspended. */
    Optional<Connection.Grant> requestGrant(long workspaceId);

    /** Only a newer credential of the same active connection and lifecycle. */
    Optional<Connection.Grant> renewed(Connection.Grant start);
}
