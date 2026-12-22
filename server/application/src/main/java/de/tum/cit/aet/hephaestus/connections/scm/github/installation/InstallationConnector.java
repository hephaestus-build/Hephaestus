package de.tum.cit.aet.hephaestus.connections.scm.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import java.util.List;
import java.util.Set;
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
    private final SourceProviderNamespaces sourceNamespaces;
    private final ProviderResourceRepairs resourceRepairs;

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
        String instanceKey = Long.toString(installationId);
        // It may retire one connection and then activate this one, which registers its namespace.
        sourceNamespaces.holdBeforeConnection();
        resourceRepairs.requireAdoptable(
                new ConnectionTarget(IntegrationKind.GITHUB, workspaceId, instanceKey, null),
                new GitHubAppConfig(installationId, appId, accountLogin, null, Set.of()),
                null);

        // Invariant: one ACTIVE GitHub Connection per workspace.
        for (Connection existing : connectionRepository.findByWorkspaceIdAndStateAndKindIn(
                workspaceId, IntegrationState.ACTIVE, List.of(IntegrationKind.GITHUB))) {
            if (instanceKey.equals(existing.getInstanceKey())) {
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
                .findByWorkspaceIdAndKindAndInstanceKey(workspaceId, IntegrationKind.GITHUB, instanceKey)
                .orElseGet(() -> {
                    Connection fresh = new Connection(
                            workspaceId,
                            IntegrationKind.GITHUB,
                            instanceKey,
                            new GitHubAppConfig(installationId, appId, accountLogin, null, Set.of()));
                    fresh.setDisplayName(accountLogin);
                    return connectionRepository.save(fresh);
                });

        // Refresh accountLogin/orgLogin if renamed since first bind.
        if (accountLogin != null
                && !accountLogin.isBlank()
                && connection.getConfig() instanceof GitHubAppConfig current
                && !accountLogin.equals(current.orgLogin())) {
            connection.setConfig(new GitHubAppConfig(
                    installationId, appId, accountLogin, current.serverUrl(), current.enabledStreams()));
            connection.setDisplayName(accountLogin);
            connection = connectionRepository.save(connection);
        }

        if (connection.getState() != IntegrationState.ACTIVE) {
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
