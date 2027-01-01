package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Read-only sync state for one integration kind. Implementations must not call vendor APIs. */
public interface ConnectionSyncStateProvider {
    IntegrationKind kind();

    /** Connection-level snapshot: webhook registration, next scheduled run, rate limit, backfill rollup. */
    ConnectionSyncDetails describe(WorkspaceConnectionRef ref, long connectionId);

    /** The time between two scheduled syncs, or null without a regular schedule. It reads no connection and no token. */
    @Nullable
    Duration syncInterval();

    /** The kind of work that a monitor names, if this integration monitors a work item. */
    default Optional<ItemKind> monitoredKind() {
        return Optional.empty();
    }

    /** Unified per-resource rows (repos / channels / collections) for this connection. */
    List<SyncResourceState> resources(WorkspaceConnectionRef ref, long connectionId);
}
