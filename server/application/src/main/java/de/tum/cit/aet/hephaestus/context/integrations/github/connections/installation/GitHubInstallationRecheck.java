package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActivationCheck;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Reads an installation from GitHub again after its connection committed. The connection was decided on an earlier read.
 * GitHub can suspend or remove the installation after that read, and its event then finds no connected workspace and
 * changes nothing. An event after this read finds the workspace.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubInstallationRecheck implements ActivationCheck {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationRecheck.class);

    private final GitHubAppTokenService appTokens;
    private final InstallationConnector connector;
    private final GitHubInstallationBinding binding;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public void check(long workspaceId, long connectionId) {
        if (!appTokens.isAppConfigured()) return;
        connector
                .installationOfApp(workspaceId, connectionId, appTokens.appId())
                .ifPresent(id -> recheck(workspaceId, connectionId, id));
    }

    private void recheck(long workspaceId, long connectionId, long installationId) {
        try {
            if (!appTokens.isInstallationSuspended(installationId)) return;
            log.info("Suspended installation after its connection: installationId={}", installationId);
            binding.reportSuspension(workspaceId, connectionId, installationId, true);
            // The event that ended the suspension can have run between the read and the pause.
            if (appTokens.isInstallationSuspended(installationId)) return;
            binding.reportSuspension(workspaceId, connectionId, installationId, false);
        } catch (InstallationNotFoundException removed) {
            binding.end(workspaceId, connectionId, installationId);
        }
    }
}
