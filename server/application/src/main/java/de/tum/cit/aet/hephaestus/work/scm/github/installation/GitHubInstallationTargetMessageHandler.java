package de.tum.cit.aet.hephaestus.work.scm.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.AbstractIntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.scm.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.connections.scm.github.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.dto.GitHubInstallationTargetEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubWorkspaceProvisioningAdapter;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles GitHub installation_target webhook events.
 */
@Component
@ConditionalOnServerRole
public class GitHubInstallationTargetMessageHandler
        extends AbstractIntegrationMessageHandler<GitHubInstallationTargetEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationTargetMessageHandler.class);

    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final GitHubWorkspaceProvisioningAdapter provisioning;
    private final OrganizationService organizationService;
    private final IdentityProviderLookup identityProviders;

    GitHubInstallationTargetMessageHandler(
            GitHubWorkspaceProvisioningAdapter provisioning,
            OrganizationService organizationService,
            IdentityProviderLookup identityProviders,
            EventPayloadDeserializer deserializer,
            TransactionTemplate transactionTemplate) {
        super(
                IntegrationKind.GITHUB,
                "installation." + GitHubEventType.INSTALLATION_TARGET.getValue(),
                GitHubInstallationTargetEventDTO.class,
                deserializer,
                transactionTemplate);
        this.provisioning = provisioning;
        this.organizationService = organizationService;
        this.identityProviders = identityProviders;
    }

    @Override
    protected void dispatchEvent(GitHubInstallationTargetEventDTO event, Instant arrivedAt) {
        handleOnce(() -> handleEvent(event, arrivedAt));
    }

    @Override
    protected void handleEvent(GitHubInstallationTargetEventDTO event) {
        handleEvent(event, Instant.EPOCH);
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

        provisioning.onAccountRenamed(installationId, previousLogin, newLogin, arrivedAt);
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
