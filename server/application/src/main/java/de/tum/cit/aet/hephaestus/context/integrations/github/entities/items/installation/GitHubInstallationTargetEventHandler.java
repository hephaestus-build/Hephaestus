package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubInstallationTarget;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.dto.GitHubInstallationTargetEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.lifecycle.GitHubInstallationLifecycle;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handles GitHub installation_target webhook events.
 */
@Component
@ConditionalOnServerRole
public class GitHubInstallationTargetEventHandler extends WorkEventHandling<GitHubInstallationTargetEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationTargetEventHandler.class);

    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final GitHubInstallationLifecycle installationLifecycle;
    private final OrganizationService organizationService;
    private final IdentityProviderLookup identityProviders;

    GitHubInstallationTargetEventHandler(
            GitHubInstallationLifecycle installationLifecycle,
            OrganizationService organizationService,
            IdentityProviderLookup identityProviders) {
        this.installationLifecycle = installationLifecycle;
        this.organizationService = organizationService;
        this.identityProviders = identityProviders;
    }

    @Override
    public String tool() {
        return "github";
    }

    @Override
    public String eventName() {
        return "installation.installation_target";
    }

    @Override
    protected Class<GitHubInstallationTargetEventDTO> payloadType() {
        return GitHubInstallationTargetEventDTO.class;
    }

    @Override
    protected void handlePayload(Event delivery, GitHubInstallationTargetEventDTO event, EventSteps attempt) {
        boolean renamed = delivery.connection() instanceof GitHubInstallationTarget verified
                ? verified.renamed()
                : "renamed".equalsIgnoreCase(event.action());
        if (renamed) writeOnce(attempt, () -> handleEvent(delivery, event, delivery.receivedAt()));
    }

    private void handleEvent(Event delivery, GitHubInstallationTargetEventDTO event, Instant arrivedAt) {
        Long workspaceId = delivery.workspaceId();
        Long connectionId = delivery.connectionId();
        if (workspaceId == null || connectionId == null) return;
        var installation = event.installation();
        var account = event.account();

        if (installation == null || account == null) {
            log.warn("Received installation_target rename with missing data");
            return;
        }

        long installationId = installation.id();
        String newLogin = account.login();

        if (newLogin == null || newLogin.isBlank()) {
            log.warn("Skipped installation_target event: reason=emptyLogin, installationId={}", installationId);
            return;
        }

        String previousLogin = null;
        if (event.changes() != null && event.changes().login() != null) {
            previousLogin = event.changes().login().from();
        }

        if (account.id() == null
                || !installationLifecycle.handleAccountRename(
                        workspaceId, connectionId, installationId, account.id(), previousLogin, newLogin, arrivedAt))
            return;
        upsertOrganization(event, installationId, newLogin);

        log.info("Processed installation_target rename: installationId={}", installationId);
    }

    private void upsertOrganization(GitHubInstallationTargetEventDTO event, long installationId, String login) {
        if (!"Organization".equalsIgnoreCase(event.targetType())) {
            return;
        }

        var account = event.account();
        if (account == null || account.id() == null) {
            log.warn("Skipped organization upsert: reason=missingAccountDetails, installationId={}", installationId);
            return;
        }

        Long serverId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException("IdentityProvider not found for GitHub"));
        organizationService.upsertIdentity(account.id(), login, Objects.requireNonNull(serverId));
    }
}
