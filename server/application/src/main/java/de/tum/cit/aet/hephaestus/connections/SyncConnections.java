package de.tum.cit.aet.hephaestus.connections;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The connection facts needed to report and start a sync in one workspace. */
public interface SyncConnections {
    Optional<Source> findForSync(long workspaceId, long connectionId);

    /** Reads the current state under the lifecycle lock. The caller must insert the job in this transaction. */
    Optional<Source> holdForSync(long workspaceId, long connectionId);

    Optional<ConnectionProblem> findProblem(long workspaceId, long connectionId);

    record Source(
            long workspaceId,
            long connectionId,
            IntegrationKind kind,
            ConnectionState state,
            @Nullable String providerAccountId) {
        public WorkspaceConnectionRef toRef() {
            return new WorkspaceConnectionRef(kind, workspaceId, providerAccountId, connectionId);
        }
    }
}
