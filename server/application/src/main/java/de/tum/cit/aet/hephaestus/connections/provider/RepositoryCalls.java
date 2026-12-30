package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** Selects a repository connection for a read. Each client supplies its own access type. */
@NamedInterface(name = "provider", propagate = false)
public interface RepositoryCalls<A> {
    /**
     * The sole active connection of this tool. Reads follow a renewed token and stop after a disconnect or reconnect.
     *
     * @throws IllegalStateException if the workspace has no usable connection of this tool
     */
    A ofWorkspace(long workspaceId);

    /** Only this connection and its current credential may serve the request, including retries. */
    default A ofWorkspace(long workspaceId, long connectionId) {
        return ofWorkspace(workspaceId, connectionId, ConnectionPurpose.WORK);
    }

    /** As {@link #ofWorkspace(long, long)}, retaining this purpose on each attempt. */
    A ofWorkspace(long workspaceId, long connectionId, ConnectionPurpose purpose);

    /** The last known rate limit of the sole active connection of this tool, without a provider call. */
    Optional<RateLimitSnapshot> limitOf(long workspaceId);

    /** The last known rate limit for this connection, without a provider call. */
    Optional<RateLimitSnapshot> limitOf(long workspaceId, long connectionId);
}
