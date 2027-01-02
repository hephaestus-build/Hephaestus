package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubEventType;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** A delivery changes only the workspace connection that received it. */
@Component
@ConditionalOnServerRole
public class GitHubInstallationEventHandler extends ProviderEventHandling<GitHubInstallationEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationEventHandler.class);

    private final GitHubInstallationBinding binding;
    private final GitHubAppTokenService gitHubAppTokenService;

    GitHubInstallationEventHandler(GitHubInstallationBinding binding, GitHubAppTokenService gitHubAppTokenService) {
        this.binding = binding;
        this.gitHubAppTokenService = gitHubAppTokenService;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "installation." + GitHubEventType.INSTALLATION.getValue();
    }

    @Override
    protected Class<GitHubInstallationEventDTO> payloadType() {
        return GitHubInstallationEventDTO.class;
    }

    /**
     * Calls GitHub first, with no transaction open: it reads GitHub's current installation status. Then it changes the
     * workspace in one short transaction. A slow provider API therefore holds no database connection and no workspace row lock.
     */
    @Override
    protected void handlePayload(Event delivery, GitHubInstallationEventDTO event, EventSteps attempt) {
        var installation = event.installation();
        if (installation == null || installation.id() == null) {
            log.warn("Received installation event with missing data: action={}", event.action());
            return;
        }
        GitHubInstallationAction.Installation action;
        if (delivery.connection() instanceof GitHubInstallationAction.Delivery verified) {
            if (!(verified.action() instanceof GitHubInstallationAction.Installation installationAction)) return;
            action = installationAction;
        } else action = event.actionType();
        Long workspaceId = delivery.workspaceId();
        Long connectionId = delivery.connectionId();
        if (workspaceId == null || connectionId == null || action == GitHubInstallationAction.Installation.UNKNOWN)
            return;
        long id = installation.id();
        if (action == GitHubInstallationAction.Installation.DELETED) {
            writeOnce(attempt, () -> binding.end(workspaceId, connectionId, id));
            return;
        }
        // A late suspension cannot reverse a later restoration. A transient failure leaves the event for retry.
        try {
            boolean suspended = gitHubAppTokenService.isInstallationSuspended(id);
            writeOnce(attempt, () -> binding.reportSuspension(workspaceId, connectionId, id, suspended));
        } catch (InstallationNotFoundException gone) {
            writeOnce(attempt, () -> binding.end(workspaceId, connectionId, id));
        }
    }
}
