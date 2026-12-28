package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The connection facts needed to report and start a sync in one workspace. */
@NamedInterface(name = "connection", propagate = false)
public interface SyncConnections {
    /** Tools with a connection on record, including the ones that have since disconnected. */
    Set<IntegrationKind> recordedKinds(long workspaceId);

    Optional<Source> findForSync(long workspaceId, long connectionId);

    /** Reads the current state under the lifecycle lock. The caller must insert the job in this transaction. */
    Optional<Source> holdForSync(long workspaceId, long connectionId);

    /** The active connections of these tools in every workspace, also in one that is paused. */
    List<Active> findActive(Set<IntegrationKind> kinds);

    boolean hasProblem(long workspaceId, long connectionId);

    /** Whether the provider suspends the access of the connection, so that a sync could read nothing. */
    boolean providerSuspended(long workspaceId, long connectionId);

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
            long generation) {
        public WorkspaceConnectionRef toRef() {
            return new WorkspaceConnectionRef(kind, workspaceId, providerAccountId, connectionId);
        }
    }
}
