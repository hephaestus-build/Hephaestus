package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import java.util.List;
import java.util.Optional;

/** Read-only sync state for one integration kind. Implementations must not call vendor APIs. */
public interface ConnectionSyncStateProvider {
    IntegrationKind kind();

    /** Connection-level snapshot: webhook registration, next scheduled run, rate limit, backfill rollup. */
    ConnectionSyncDetails describe(WorkspaceConnectionRef ref, long connectionId);

    /** The kind of work that a monitor names, if this integration monitors a work item. */
    default Optional<ItemKind> monitoredKind() {
        return Optional.empty();
    }

    /** Unified per-resource rows (repos / channels / collections) for this connection. */
    List<SyncResourceState> resources(WorkspaceConnectionRef ref, long connectionId);
}
