package de.tum.cit.aet.hephaestus.context.connections.contract;

import java.util.Optional;

/** Rate limits that the repository client has already observed. */
public interface RepositoryLimits {
    /** The last known rate limit of the sole active connection of this tool, without a provider call. */
    Optional<RateLimitSnapshot> limitOf(long workspaceId);

    /** The last known rate limit for this connection, without a provider call. */
    Optional<RateLimitSnapshot> limitOf(long workspaceId, long connectionId);
}
