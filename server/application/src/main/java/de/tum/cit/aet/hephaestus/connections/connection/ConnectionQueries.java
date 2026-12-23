package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Connection metadata for consumers outside the owning module. Never includes credentials. */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionQueries {
    List<ConnectionView> findByWorkspaceId(long workspaceId);

    /** All recorded installation keys, including removed installations. Closing a workspace keeps this history. */
    List<String> findAppInstallationKeys(long workspaceId, IntegrationKind kind);

    List<Long> findWorkspaceIdsByKindAndState(IntegrationKind kind, ConnectionState state);

    /** The workspace's connections that their provider removed and whose data is not erased yet, the latest date first. */
    List<ConnectionView> findAwaitingErasure(long workspaceId, IntegrationKind kind);

    /** When the data of this ended connection is erased; empty when none waits, for example after an earlier erasure. */
    Optional<Instant> findErasureDate(long workspaceId, long connectionId);

    /** The connection that is active now. A step that waits after this keeps the ID that it got. */
    Optional<ConnectionSnapshot> findActive(long workspaceId, IntegrationKind kind);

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

    @NamedInterface(name = "connection", propagate = false)
    record ConnectionSnapshot(long id, long version, ConnectionConfig config) {}

    @NamedInterface(name = "connection", propagate = false)
    record ConnectionView(
            long id,
            IntegrationKind kind,
            ConnectionState state,
            ConnectionConfig config,
            @Nullable String providerAccountId,
            @Nullable String displayName) {}
}
