package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What GitHub's settings add when Connection connects a workspace to an installation of the GitHub App. */
@Component
@RequiredArgsConstructor
public class InstallationConnector {
    private final ConnectionProvisioning connect;
    private final StoredConnectionQuery connections;
    private final ConnectionSettings connectionSettings;

    /**
     * Connects the workspace to {@code installationId} as {@link ConnectionProvisioning#withInstallation} describes. The
     * caller can have no proof that the installation belongs to {@code appId}, so a connection that exists keeps its
     * App ID. {@link #recordApp} stores one with proof.
     */
    @Transactional
    public void toInstallation(
            long workspaceId, long appId, long installationId, @Nullable String accountLogin, String correlationId) {
        connect.withInstallation(
                workspaceId, new GitHubAppConfig(installationId, appId, null), accountLogin, correlationId);
    }

    /** The workspace is bound to an erased person's account, as {@link ConnectionProvisioning#leaveLoginToPurge} says. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void leaveLoginToPurge(long workspaceId) {
        connect.leaveLoginToPurge(workspaceId, IntegrationKind.GITHUB);
    }

    /**
     * Records {@code appId} on the workspace's active connection to {@code installationId} if it has no App ID. The
     * caller proved that the installation belongs to this App. Another App can be configured since the connection was
     * made, and a removal that asks with the wrong App reads the installation as absent. An App ID that is set stays.
     */
    @Transactional
    public void recordApp(long workspaceId, long installationId, long appId) {
        if (connections
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .filter(active -> lacksApp(active.config(), installationId))
                .isEmpty()) return;
        connectionSettings.update(
                workspaceId,
                IntegrationKind.GITHUB,
                current -> current instanceof GitHubAppConfig app && lacksApp(app, installationId)
                        ? new GitHubAppConfig(installationId, appId, app.serverUrl())
                        : current);
    }

    /**
     * The installation of this connection while it is active and belongs to the App {@code appId}. Another App does not
     * know the installation, and its 404 does not mean that the installation is gone.
     */
    @Transactional(readOnly = true)
    public Optional<Long> installationOfApp(long workspaceId, long connectionId, long appId) {
        return connections
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .filter(connection -> connection.id() == connectionId)
                .map(StoredConnection::config)
                .flatMap(config -> config instanceof GitHubAppConfig app && Objects.equals(app.appId(), appId)
                        ? Optional.ofNullable(app.installationId())
                        : Optional.empty());
    }

    private static boolean lacksApp(ConnectionConfig config, long installationId) {
        return config instanceof GitHubAppConfig app
                && app.appId() == null
                && Objects.equals(app.installationId(), installationId);
    }

    /** Whether the workspace reads GitHub with a stored token. An installation does not replace that. */
    public boolean usesToken(long workspaceId) {
        return connections
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .filter(active -> active.config() instanceof GitHubPatConfig)
                .filter(StoredConnection::hasCredentials)
                .isPresent();
    }
}
