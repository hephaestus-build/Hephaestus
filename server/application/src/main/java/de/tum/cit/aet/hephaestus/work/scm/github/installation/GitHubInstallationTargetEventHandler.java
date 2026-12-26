package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationTargetEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationLifecycle;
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
public class GitHubInstallationTargetEventHandler implements ProviderEventHandler<GitHubInstallationTargetEventDTO> {
    private static final EventTypeKey KEY =
            new EventTypeKey(IntegrationKind.GITHUB, "installation." + GitHubEventType.INSTALLATION_TARGET.getValue());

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
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<GitHubInstallationTargetEventDTO> payloadType() {
        return GitHubInstallationTargetEventDTO.class;
    }

    @Override
    public void handle(GitHubInstallationTargetEventDTO event, EventAttempt attempt) {
        attempt.once(() -> handleEvent(event, attempt.stored().receivedAt()));
    }

    private void handleEvent(GitHubInstallationTargetEventDTO event, Instant arrivedAt) {
        if (event.actionType() != GitHubInstallationAction.InstallationTarget.RENAMED) {
            return;
        }

        var installation = event.installation();
        var account = event.account();

        if (installation == null || account == null) {
            log.warn("Received installation_target event with missing data: action={}", event.action());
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

        installationLifecycle.handleAccountRename(installationId, previousLogin, newLogin, arrivedAt);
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

        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException("IdentityProvider not found for GitHub"));
        organizationService.upsertIdentity(account.id(), login, Objects.requireNonNull(providerId));
    }
}
