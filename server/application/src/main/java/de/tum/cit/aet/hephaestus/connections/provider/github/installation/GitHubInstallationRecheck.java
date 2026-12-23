package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads an installation from GitHub again after its connection committed. The connection was decided on an earlier read.
 * GitHub can suspend or remove the installation after that read, and its event then finds no connected workspace and
 * changes nothing. An event after this read finds the workspace.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubInstallationRecheck {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationRecheck.class);

    private final GitHubAppTokenService appTokens;
    private final ConnectionQueries connections;
    private final GitHubInstallationBinding binding;
    private final InstallationListener work;
    private final TransactionTemplate transactions;

    /** If GitHub does not answer, the event publication registry delivers the event again. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        if (event.kind() != IntegrationKind.GITHUB || !appTokens.isAppConfigured()) return;
        activeInstallation(event).ifPresent(this::recheck);
    }

    private Optional<Long> activeInstallation(ConnectionLifecycleEvent.Activated event) {
        return connections.findByWorkspaceId(event.workspaceId()).stream()
                .filter(connection -> connection.id() == event.connectionId())
                .filter(connection -> connection.state() == ConnectionState.ACTIVE)
                .flatMap(connection ->
                        connection.config() instanceof GitHubAppConfig app ? Stream.of(app) : Stream.empty())
                // Another App does not know the installation, and its 404 does not mean that the installation is gone.
                .filter(app -> Objects.equals(app.appId(), appTokens.appId()))
                .flatMap(app -> Stream.ofNullable(app.installationId()))
                .findFirst();
    }

    private void recheck(long installationId) {
        try {
            if (!appTokens.isInstallationSuspended(installationId)) return;
            log.info("Suspended installation after its connection: installationId={}", installationId);
            appTokens.markInstallationSuspended(installationId);
            work.onInstallationSuspended(installationId);
            // The event that ended the suspension can have run between the read and the pause.
            if (appTokens.isInstallationSuspended(installationId)) return;
            appTokens.markInstallationActive(installationId);
            transactions.executeWithoutResult(status -> {
                work.onInstallationResumed(installationId);
                binding.requestSync(installationId);
            });
        } catch (InstallationNotFoundException removed) {
            binding.end(installationId);
        }
    }
}
