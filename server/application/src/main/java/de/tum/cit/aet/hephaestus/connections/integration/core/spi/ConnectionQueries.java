package de.tum.cit.aet.hephaestus.connections.integration.core.spi;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Connection metadata for consumers outside the owning module. Never includes credentials. */
public interface ConnectionQueries {
    List<WebhookRoute> findActiveOutlineRoutes();

    List<ConnectionView> findByWorkspaceId(long workspaceId);

    /** How each connection of the workspace is set up, in every state. An answer for admins only. */
    List<ConnectionSetup> findSetups(long workspaceId);

    List<Long> findWorkspaceIdsByKindAndState(IntegrationKind kind, IntegrationState state);

    Optional<ConnectionSnapshot> findActive(long workspaceId, IntegrationKind kind);

    Optional<ConnectionConfig> findActiveOrSuspendedConfig(long workspaceId, IntegrationKind kind);

    boolean hasConnectionInState(long workspaceId, IntegrationKind kind, IntegrationState state);

    Optional<ConnectionView> findReferenced(IntegrationRef ref);

    /** A delivery may resume its own removal until a newer source takes over. */
    interface SourceRemoval {
        boolean endsWorkspaceSource(IntegrationRef ref, String eventType, String correlationId);
    }

    /** The recorder caches the ID and checks it again under a lock before each write. */
    interface Activity {
        Optional<Long> findActiveId(long workspaceId, IntegrationKind kind);

        /** Holds the active row until the caller commits its activity write. */
        boolean holdForActivity(long workspaceId, long connectionId);
    }

    record ConnectionSnapshot(long id, long version, ConnectionConfig config) {}

    record ConnectionView(
            long id,
            IntegrationKind kind,
            IntegrationState state,
            ConnectionConfig config,
            @Nullable String instanceKey,
            @Nullable String displayName) {}

    /**
     * @param appInstallation whether the connection is an installation of the GitHub App
     * @param credentialsStored whether a credential is stored, also one that no configured key can read. An installation
     *     of the GitHub App has none: what it stores is the identity of the installation.
     */
    record ConnectionSetup(long connectionId, boolean appInstallation, boolean credentialsStored) {}

    record WebhookRoute(long workspaceId, @Nullable String route) {}
}
