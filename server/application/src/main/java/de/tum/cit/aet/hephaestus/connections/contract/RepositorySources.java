package de.tum.cit.aet.hephaestus.connections.contract;

import java.util.Optional;

public interface RepositorySources {
    /**
     * The identity provider of the workspace's active repository source, once anything from that server was recorded.
     *
     * @throws IllegalStateException when the workspace has more than one active source connection
     */
    Optional<Long> providerId(long workspaceId);
}
