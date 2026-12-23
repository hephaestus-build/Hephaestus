package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Gives a workspace the connection of a GitHub App installation, in the transaction of the caller. */
@Component
@RequiredArgsConstructor
public class InstallationConnector {
    private final ConnectionRepository connectionRepository;
    private final ConnectionLifecycle connectionLifecycle;
    private final ConnectionSettings connectionSettings;
    private final SourceProviderNamespaces sourceNamespaces;
    private final ProviderResourceOperations resourceOperations;

    /**
     * Connects the workspace to {@code installationId} of the GitHub App and ends any other GitHub connection of it.
     * An active connection to the installation stays as it is.
     *
     * @return whether this call activated the connection
     * @throws IllegalStateException if an admin disconnected the installation, or ended it after it was read
     * @throws org.springframework.web.server.ResponseStatusException if the removal of the installation at GitHub is
     *     still unresolved
     */
    @Transactional
    public boolean toInstallation(
            long workspaceId, long appId, long installationId, @Nullable String accountLogin, String correlationId) {
        String providerAccountId = Long.toString(installationId);
        // It may retire one connection and then activate this one, which registers its namespace.
        sourceNamespaces.holdBeforeConnection();
        resourceOperations.requireAdoptable(
                new ConnectionTarget(IntegrationKind.GITHUB, workspaceId, null),
                new GitHubAppConfig(installationId, appId, null),
                null);

        // Invariant: one ACTIVE GitHub Connection per workspace.
        for (Connection existing : connectionRepository.findByWorkspaceIdAndStateAndKindIn(
                workspaceId, ConnectionState.ACTIVE, List.of(IntegrationKind.GITHUB))) {
            if (providerAccountId.equals(existing.getProviderAccountId())) {
                continue;
            }
            connectionLifecycle.replace(
                    existing,
                    new Cause(
                            "REPLACED_BY_INSTALL",
                            "SYSTEM",
                            "github-install-" + installationId,
                            correlationId + "-retire-" + existing.getId(),
                            "Replaced by GitHub App installation " + installationId));
        }

        Connection connection = connectionRepository
                .findByProviderAccount(workspaceId, IntegrationKind.GITHUB, providerAccountId)
                .orElseGet(() -> {
                    Connection fresh = new Connection(
                            workspaceId, IntegrationKind.GITHUB, new GitHubAppConfig(installationId, appId, null));
                    fresh.setDisplayName(accountLogin);
                    return connectionRepository.save(fresh);
                });

        // The account can have a new name since the first bind.
        if (accountLogin != null && !accountLogin.isBlank() && !accountLogin.equals(connection.getDisplayName())) {
            connection.setDisplayName(accountLogin);
            connection = connectionRepository.save(connection);
        }

        if (connection.getState() != ConnectionState.ACTIVE) {
            // A connection that ended is refused, and the refusal rolls back what the caller wrote for the bind.
            connectionLifecycle.connectNew(
                    connection,
                    new Cause(
                            "INSTALL_BIND",
                            "GITHUB_WEBHOOK",
                            "github-install-" + installationId,
                            correlationId,
                            "Linked workspace to GitHub App installation " + installationId));
            return true;
        }
        return false;
    }

    /**
     * Records {@code appId} on the active connection to {@code installationId} that has no App ID. The caller proved
     * that the installation belongs to this App. Another App can be configured since the connection was made, and a
     * removal that asks with the wrong App reads the installation as absent. An App ID that is set stays.
     */
    @Transactional
    public void recordApp(long installationId, long appId) {
        for (Connection connection : connectionRepository.findAllByKindAndProviderAccountIdAndStateIn(
                IntegrationKind.GITHUB, Long.toString(installationId), List.of(ConnectionState.ACTIVE))) {
            if (!lacksApp(connection.getConfig(), installationId)) continue;
            connectionSettings.update(
                    connection.getWorkspaceId(),
                    IntegrationKind.GITHUB,
                    current -> current instanceof GitHubAppConfig app && lacksApp(app, installationId)
                            ? new GitHubAppConfig(installationId, appId, app.serverUrl())
                            : current);
        }
    }

    /**
     * The installation of this connection while it is active and belongs to the App {@code appId}. Another App does not
     * know the installation, and its 404 does not mean that the installation is gone.
     */
    @Transactional(readOnly = true)
    public Optional<Long> installationOfApp(long workspaceId, long connectionId, long appId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .filter(connection -> connection.getId() == connectionId)
                .map(Connection::getConfig)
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
    @Transactional(readOnly = true)
    public boolean usesToken(long workspaceId) {
        return connectionRepository
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .filter(connection -> connection.getConfig() instanceof GitHubPatConfig)
                .filter(Connection::hasCredentials)
                .isPresent();
    }
}
