package de.tum.cit.aet.hephaestus.connections.scm.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.inbox.AbstractIntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.RepositorySnapshot;
import de.tum.cit.aet.hephaestus.connections.scm.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.connections.scm.github.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.scm.github.installation.dto.GitHubInstallationEventDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Binds a GitHub App installation to its workspace, and follows its suspension and its end, as GitHub reports them. */
@Component
@ConditionalOnServerRole
public class GitHubInstallationMessageHandler extends AbstractIntegrationMessageHandler<GitHubInstallationEventDTO> {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationMessageHandler.class);

    private final GitHubInstallationBinding binding;
    private final ProvisioningListener provisioningListener;
    private final GitHubAppTokenService gitHubAppTokenService;

    GitHubInstallationMessageHandler(
            GitHubInstallationBinding binding,
            ProvisioningListener provisioningListener,
            GitHubAppTokenService gitHubAppTokenService,
            EventPayloadDeserializer deserializer,
            TransactionTemplate transactionTemplate) {
        super(
                IntegrationKind.GITHUB,
                "installation." + GitHubEventType.INSTALLATION.getValue(),
                GitHubInstallationEventDTO.class,
                deserializer,
                transactionTemplate);
        this.binding = binding;
        this.provisioningListener = provisioningListener;
        this.gitHubAppTokenService = gitHubAppTokenService;
    }

    /** Every action handles here: the default dispatch would hold its transaction across the GitHub status read. */
    @Override
    protected void dispatchEvent(GitHubInstallationEventDTO event) {
        handleEvent(event);
    }

    /**
     * Calls GitHub first, with no transaction open: it reads GitHub's current installation status. Then it changes the
     * workspace in one short transaction. A slow provider API therefore holds no database connection and no workspace row lock.
     */
    @Override
    protected void dispatchEvent(GitHubInstallationEventDTO event, Instant arrivedAt) {
        handleEvent(event, arrivedAt);
    }

    @Override
    protected void handleEvent(GitHubInstallationEventDTO event) {
        handleEvent(event, Instant.EPOCH);
    }

    private void handleEvent(GitHubInstallationEventDTO event, Instant arrivedAt) {
        var installation = event.installation();
        if (installation == null || installation.id() == null) {
            log.warn("Received installation event with missing data: action={}", event.action());
            return;
        }
        GitHubInstallationAction.Installation action = event.actionType();
        ProviderStatus status = readsStatus(action) ? readStatus(installation.id()) : ProviderStatus.NOT_READ;
        handleOnce(() -> apply(event, installation, action, status, arrivedAt));
    }

    /** GitHub's installation status, as read before the transaction. */
    private enum ProviderStatus {
        NOT_READ,
        ACTIVE,
        SUSPENDED,
        GONE,
        UNKNOWN
    }

    /**
     * The webhook action is only a trigger: the current state comes from the API. A late event of an uninstalled
     * installation then reads GONE, so it cannot bind the installation to its closed workspace again.
     */
    private static boolean readsStatus(GitHubInstallationAction.Installation action) {
        return action != GitHubInstallationAction.Installation.DELETED;
    }

    private ProviderStatus readStatus(long installationId) {
        try {
            return gitHubAppTokenService.isInstallationSuspended(installationId)
                    ? ProviderStatus.SUSPENDED
                    : ProviderStatus.ACTIVE;
        } catch (InstallationNotFoundException e) {
            return ProviderStatus.GONE;
        } catch (UncheckedIOException e) {
            log.warn(
                    "Failed to verify installation status via API, skipping status update: installationId={},"
                            + " error={}",
                    installationId,
                    e.getClass().getSimpleName());
            return ProviderStatus.UNKNOWN;
        }
    }

    private void apply(
            GitHubInstallationEventDTO event,
            GitHubInstallationEventDTO.GitHubInstallationDTO installation,
            GitHubInstallationAction.Installation action,
            ProviderStatus status,
            Instant arrivedAt) {
        var account = installation.account();
        String accountLogin = account != null ? account.login() : null;
        long installationId = installation.id();

        log.debug("Received installation event: action={}, installationId={}", event.action(), installationId);

        // Handle deletion early - no scope provisioning needed
        if (action == GitHubInstallationAction.Installation.DELETED) {
            log.info("Processed installation deletion: installationId={}", installationId);
            binding.end(installationId);
            return;
        }

        // A suspension changes only the status. A confirmed end of one also binds an installation without a workspace.
        if (action == GitHubInstallationAction.Installation.SUSPEND
                || (action == GitHubInstallationAction.Installation.UNSUSPEND && status != ProviderStatus.ACTIVE)) {
            applyVerifiedStatus(installationId, status);
            return;
        }

        String repositorySelection = installation.repositorySelection();
        String avatarUrl = account != null ? account.avatarUrl() : null;
        Long accountId = account != null ? account.id() : null;
        AccountType accountType = account != null && "Organization".equalsIgnoreCase(account.type())
                ? AccountType.ORGANIZATION
                : AccountType.USER;

        // Extract repository snapshots from the installation event payload
        // These are provided for "created" events with "selected" repository selection
        List<RepositorySnapshot> repositories = event.repositories() != null
                ? event.repositories().stream()
                        .map(ref -> new RepositorySnapshot(
                                Objects.requireNonNull(ref.id()),
                                ref.fullName(),
                                ref.name(),
                                ref.isPrivate(),
                                arrivedAt))
                        .toList()
                : Collections.emptyList();

        InstallationData installationData =
                new InstallationData(installationId, accountId, accountLogin, accountType, avatarUrl, repositories);

        if (action == GitHubInstallationAction.Installation.UNSUSPEND) {
            unsuspended(installationData, repositorySelection);
            return;
        }

        // A replayed or late event must not bind an installation that no longer exists, or reactivate a suspended one.
        if (status == ProviderStatus.GONE) {
            log.info(
                    "Installation no longer exists on GitHub, skipping workspace creation: installationId={}",
                    installationId);
            return;
        }
        if (status == ProviderStatus.SUSPENDED) {
            log.info(
                    "Installation created event received but installation is currently suspended, marking suspended:"
                            + " installationId={}",
                    installationId);
            gitHubAppTokenService.markInstallationSuspended(installationId);
            // The mark keeps the installation from a workspace. The workspace that it already has pauses.
            binding.report(installationData, RepositorySelection.SELECTED);
            provisioningListener.onInstallationReported(installationData, repositorySelection);
            provisioningListener.onInstallationSuspended(installationId);
            return;
        }

        binding.report(installationData, RepositorySelection.SELECTED);
        provisioningListener.onInstallationReported(installationData, repositorySelection);

        // A failed status read must not release a pause.
        if (action == GitHubInstallationAction.Installation.CREATED && status == ProviderStatus.ACTIVE) {
            provisioningListener.onInstallationResumed(installationId);
        }
    }

    /**
     * An installation that GitHub created while it was suspended got no workspace, so this event binds it. A workspace
     * that was paused syncs again. One that the event binds starts its first sync by itself.
     */
    private void unsuspended(InstallationData installation, String repositorySelection) {
        long installationId = installation.installationId();
        log.info("Verified installation status via API: installationId={}, status=ACTIVE", installationId);
        gitHubAppTokenService.markInstallationActive(installationId);
        // The report holds the installation before the workspace, and only a resumed workspace takes the selection.
        var reported = binding.report(installation, null);
        provisioningListener.onInstallationResumed(installationId);
        provisioningListener.onInstallationReported(installation, repositorySelection);
        if (!reported.activated()) binding.requestSync(installationId);
    }

    /** Updates the workspace to GitHub's verified status; a status that could not be read changes nothing. */
    private void applyVerifiedStatus(long installationId, ProviderStatus status) {
        switch (status) {
            case SUSPENDED -> {
                log.info("Verified installation status via API: installationId={}, status=SUSPENDED", installationId);
                // Mark in-memory FIRST to immediately block all running threads from minting tokens
                gitHubAppTokenService.markInstallationSuspended(installationId);
                provisioningListener.onInstallationSuspended(installationId);
            }
            case ACTIVE -> {
                log.info("Verified installation status via API: installationId={}, status=ACTIVE", installationId);
                gitHubAppTokenService.markInstallationActive(installationId);
                provisioningListener.onInstallationResumed(installationId);
                binding.requestSync(installationId);
            }
            case GONE ->
                log.info("Installation no longer exists, skipping status update: installationId={}", installationId);
            case UNKNOWN, NOT_READ -> {
                // readStatus already logged why the status is unknown.
            }
        }
    }
}
