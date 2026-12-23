package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
    private final InstallationConnector connector;
    private final GitHubInstallationBinding binding;
    private final InstallationListener work;
    private final TransactionTemplate transactions;

    /** If GitHub does not answer, the event publication registry delivers the event again. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        if (event.kind() != IntegrationKind.GITHUB || !appTokens.isAppConfigured()) return;
        connector
                .installationOfApp(event.workspaceId(), event.connectionId(), appTokens.appId())
                .ifPresent(this::recheck);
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
