package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The connection facts needed to report and start a sync in one workspace. */
@NamedInterface(name = "connection", propagate = false)
public interface SyncConnections {
    Optional<Source> findForSync(long workspaceId, long connectionId);

    /** Reads the current state under the lifecycle lock. The caller must insert the job in this transaction. */
    Optional<Source> holdForSync(long workspaceId, long connectionId);

    boolean hasProblem(long workspaceId, long connectionId);

    /** Whether the provider suspends the access of the connection, so that a sync could read nothing. */
    boolean providerSuspended(long workspaceId, long connectionId);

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
