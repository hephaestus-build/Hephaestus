package de.tum.cit.aet.hephaestus.connections.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Connection metadata for consumers outside the owning module. Never includes credentials. */
public interface ConnectionQueries {
    List<WebhookRoute> findActiveOutlineRoutes();

    List<ConnectionView> findByWorkspaceId(long workspaceId);

    /** All recorded installation keys, including removed installations. Closing a workspace keeps this history. */
    List<String> findAppInstallationKeys(long workspaceId, IntegrationKind kind);

    /** The GitHub App installations of the active and suspended connections of all workspaces. */
    List<ConnectedInstallation> findConnectedInstallations();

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

    /** @param appId the app of the installation, or {@code null} if the connection does not record it */
    record ConnectedInstallation(
            long installationId, @Nullable Long appId) {}

    record WebhookRoute(long workspaceId, @Nullable String route) {}

    /** Facts about the connection that is active now. */
    interface ActiveSources {
        /** The sole active SCM provider. Multiple active SCM rows are an error. */
        Optional<IntegrationKind> findActiveProviderKind(long workspaceId);

        /** Whether the provider reported a suspension for the active connection. */
        boolean isProviderSuspended(long workspaceId, IntegrationKind kind);

        Optional<Long> findActiveId(long workspaceId, IntegrationKind kind);

        Optional<ActiveSource> findActiveSource(long workspaceId, IntegrationKind kind);
    }

    /** An active connection can lack a comparable origin. It grants no repository access in that case. */
    record ActiveSource(long connectionId, @Nullable String instanceKey, Optional<String> origin) {}
}
