package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubEventType;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationWork;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Binds a GitHub App installation to its workspace, and follows its suspension and its end, as GitHub reports them. */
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
        ProviderStatus status = readsStatus(action) ? readStatus(installation.id()) : ProviderStatus.NOT_READ;
        Instant arrivedAt = delivery.receivedAt();
        writeOnce(attempt, () -> apply(event, installation, action, status, arrivedAt));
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

        String avatarUrl = account != null ? account.avatarUrl() : null;
        Long accountId = account != null ? account.id() : null;
        GitHubAccountType accountType = account != null && "Organization".equalsIgnoreCase(account.type())
                ? GitHubAccountType.ORGANIZATION
                : GitHubAccountType.USER;

        if (InstallationWork.active()) {
            if (status != ProviderStatus.GONE) binding.pending(installationId, accountId, accountLogin, accountType);
            return;
        }

        // Extract repository snapshots from the installation event payload
        // These are provided for "created" events with "selected" repository selection
        List<FirstRepository> repositories = event.repositories() != null
                ? event.repositories().stream()
                        .map(ref -> new FirstRepository(
                                Objects.requireNonNull(ref.id()),
                                ref.fullName(),
                                ref.name(),
                                ref.isPrivate(),
                                arrivedAt))
                        .toList()
                : Collections.emptyList();

        InstallationData installationData = new InstallationData(
                installationId, accountId, accountLogin, accountType, avatarUrl, repositories, installation.htmlUrl());

        if (action == GitHubInstallationAction.Installation.UNSUSPEND) {
            unsuspended(installationData);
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
                    "Installation created event received but installation is currently suspended: installationId={}",
                    installationId);
            // It gets no workspace. The connection that it already has pauses.
            binding.reportSuspended(installationData);
            binding.reportAccount(installationData);
            binding.reportSuspension(installationId, true);
            return;
        }

        binding.report(installationData);
        binding.reportAccount(installationData);

        // A failed status read must not end a suspension.
        if (action == GitHubInstallationAction.Installation.CREATED && status == ProviderStatus.ACTIVE) {
            binding.reportSuspension(installationId, false);
        }
    }

    /**
     * An installation that GitHub created while it was suspended got no workspace, so this event binds it. Work starts
     * the sync, of a connection that was suspended and of one that the event binds.
     */
    private void unsuspended(InstallationData installation) {
        long installationId = installation.installationId();
        log.info("Verified installation status via API: installationId={}, status=ACTIVE", installationId);
        // The report holds the installation before the workspace.
        binding.report(installation);
        binding.reportSuspension(installationId, false);
        binding.reportAccount(installation);
    }

    /** Updates the workspace to GitHub's verified status; a status that could not be read changes nothing. */
    private void applyVerifiedStatus(long installationId, ProviderStatus status) {
        switch (status) {
            case SUSPENDED -> {
                log.info("Verified installation status via API: installationId={}, status=SUSPENDED", installationId);
                binding.reportSuspension(installationId, true);
            }
            case ACTIVE -> {
                log.info("Verified installation status via API: installationId={}, status=ACTIVE", installationId);
                binding.reportSuspension(installationId, false);
            }
            case GONE ->
                log.info("Installation no longer exists, skipping status update: installationId={}", installationId);
            case UNKNOWN, NOT_READ -> {
                // readStatus already logged why the status is unknown.
            }
        }
    }
}
