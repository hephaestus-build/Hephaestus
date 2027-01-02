package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The connection facts needed to report and start a sync in one workspace. */
@NamedInterface(name = "connection", propagate = false)
public interface SyncConnections {
    Optional<Source> findForSync(long workspaceId, long connectionId);

    /** Reads the current state under the lifecycle lock. The caller must insert the job in this transaction. */
    Optional<Source> holdForSync(long workspaceId, long connectionId);

    /** The active connections of these tools in every workspace, also in one that is paused. */
    List<Active> findActive(Set<IntegrationKind> kinds);

    boolean hasProblem(long workspaceId, long connectionId);

    /**
     * Whether nothing may be read or written through the active connection now: an admin holds it, or the provider
     * suspends the access. What it stored stays, and work on it waits.
     */
    boolean paused(long workspaceId, long connectionId);

    /** Whether the provider suspends the access of the active connection. Then not even a removal reaches the tool. */
    boolean suspended(long workspaceId, long connectionId);

    /** @param since when the connection last became active */
    @NamedInterface(name = "connection", propagate = false)
    record Active(long workspaceId, long connectionId, IntegrationKind kind, Instant since) {}

    @NamedInterface(name = "connection", propagate = false)
    record Source(
            long workspaceId,
            long connectionId,
            IntegrationKind kind,
            ConnectionState state,
            @Nullable String providerAccountId,
            long generation,
            @Nullable String origin) {
        public WorkspaceConnectionRef toRef() {
            return new WorkspaceConnectionRef(kind, workspaceId, providerAccountId, connectionId);
        }
    }
}
