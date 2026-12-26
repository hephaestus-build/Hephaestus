package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** What other modules may read about a connection. Never includes credentials or the stored settings. */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionQueries {
    List<ConnectionView> findByWorkspaceId(long workspaceId);

    /** All recorded installation keys, including removed installations. Closing a workspace keeps this history. */
    List<String> findAppInstallationKeys(long workspaceId, IntegrationKind kind);

    List<Long> findWorkspaceIdsByKindAndState(IntegrationKind kind, ConnectionState state);

    /** The connection that is active now. A step that waits after this keeps the ID that it got. */
    Optional<ConnectionView> findActive(long workspaceId, IntegrationKind kind);

    /**
     * The connections whose stored data a sync, a review or an answer may use: none of a suspended workspace, and none
     * while the provider refuses the credential.
     */
    List<WorkspaceConnectionRef> findActiveRefs(long workspaceId, IntegrationKind kind);

    /** When the active connection last became active; empty when no record names the time. */
    Optional<Instant> activeSince(long workspaceId, IntegrationKind kind);

    /** The connection that the reference names, whatever its state. */
    Optional<ConnectionView> findReferenced(WorkspaceConnectionRef ref);

    /** The workspace's connection to this account at the provider, whatever its state. */
    Optional<ConnectionView> findByProviderAccountId(long workspaceId, IntegrationKind kind, String providerAccountId);

    /** The recorder caches the ID and checks it again under a lock before each write. */
    @NamedInterface(name = "connection", propagate = false)
    interface Activity {
        Optional<Long> findActiveId(long workspaceId, IntegrationKind kind);

        /** Holds the active row until the caller commits its activity write. */
        boolean holdForActivity(long workspaceId, long connectionId);
    }

    /** A connection that its provider removed, while Hephaestus still stores its data. */
    @NamedInterface(name = "connection", propagate = false)
    interface Removed {
        /** Whether the connection is still in the life that ended. */
        boolean isCurrent(ConnectionLifecycleEvent.Deactivated event);

        /** The connections of the workspace whose data is not erased yet, the latest date first. */
        List<ConnectionView> findAwaitingErasure(long workspaceId, IntegrationKind kind);

        /** When the data of this ended connection is erased; empty when none waits, for example after an earlier erasure. */
        Optional<Instant> findErasureDate(long workspaceId, long connectionId);

        /**
         * When the provider removed the connection whose data is still stored, or began to refuse its credential. Until the
         * provider accepts a credential again or the erasure, only a request of the person whom the data is about can use
         * it. Empty while no such connection exists.
         */
        Optional<Instant> removedAt(long workspaceId, IntegrationKind kind);

        /** The workspaces that keep the data of a removed connection until its erasure. */
        List<Long> findRemovedWorkspaceIds(IntegrationKind kind);
    }

    @NamedInterface(name = "connection", propagate = false)
    record ConnectionView(
            long id,
            IntegrationKind kind,
            ConnectionState state,
            @Nullable String providerAccountId,
            @Nullable String displayName) {}
}
