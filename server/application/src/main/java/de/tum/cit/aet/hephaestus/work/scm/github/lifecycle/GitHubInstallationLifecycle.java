package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Observation;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceClosing;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns the uninstall, suspension, repository-selection and account-rename mutations of a GitHub App installation's
 * workspace for {@code GitHubWorkspaceProvisioningAdapter} webhook events and {@code GitHubInstallationReconciler}
 * reconciliation. {@link GitHubInstallationProvisioning} creates, links or adopts the workspace.
 */
@Component
@ConditionalOnServerRole
public class GitHubInstallationLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationLifecycle.class);

    private final WorkspaceRoots workspaces;
    private final WorkspaceClosing closing;

    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryMonitorCommands monitorCommands;
    private final RepositoryRepository repositoryRepository;
    private final RepositoryObservationStore observations;
    private final IdentityProviderLookup identityProviders;

    private final ConnectionService connectionService;
    private final IntegrationAttentionService attention;
    private final GitHubInstallationUsage usage;

    public GitHubInstallationLifecycle(
            WorkspaceRoots workspaces,
            WorkspaceLocks workspaceLocks,
            WorkspaceRepositoryMonitors monitors,
            RepositoryMonitorCommands monitorCommands,
            RepositoryRepository repositoryRepository,
            RepositoryObservationStore observations,
            IdentityProviderLookup identityProviders,
            ConnectionService connectionService,
            IntegrationAttentionService attention,
            GitHubInstallationUsage usage,
            WorkspaceClosing closing) {
        this.workspaces = workspaces;
        this.workspaceLocks = workspaceLocks;
        this.monitors = monitors;
        this.monitorCommands = monitorCommands;
        this.repositoryRepository = repositoryRepository;
        this.observations = observations;
        this.identityProviders = identityProviders;
        this.connectionService = connectionService;
        this.attention = attention;
        this.usage = usage;
        this.closing = closing;
    }

    /**
     * Vendor-side uninstall ({@code installation.deleted}) of the installation that the workspace uses: the workspace
     * closes. It stops like a suspended workspace and keeps all its data, so a new installation on the same organization
     * reopens it, and an owner can still delete it.
     *
     * <p><b>Only the installation that the workspace uses.</b> GitHub reports an uninstall also after an admin
     * disconnected GitHub here, and for an installation that a newer one replaced. Such an event changes nothing
     * ({@link GitHubInstallationUsage}).
     *
     * <p><b>Idempotent.</b> {@code installation.deleted} can be redelivered. The closing keeps its first time.
     *
     * @param installationId the GitHub App installation ID
     * @return the closed workspace, or empty if no workspace uses the installation
     */
    @Transactional
    public Optional<Workspace> closeWorkspaceForInstallation(long installationId) {
        var workspaceOpt = workspaceLocks.lockByInstallation(installationId);
        if (workspaceOpt.isEmpty()) {
            log.warn(
                    "Skipped installation closing: reason=noWorkspaceForInstallation, installationId={}",
                    installationId);
            return Optional.empty();
        }

        Workspace workspace = workspaceOpt.get();
        long workspaceId = workspace.getId();
        if (workspace.getStatus() == Workspace.WorkspaceStatus.PURGED) {
            return Optional.empty();
        }
        if (!recordUninstall(workspaceId, installationId)) {
            log.info(
                    "Skipped installation closing: reason=installationNotInUse, installationId={}, workspaceId={}",
                    installationId,
                    workspaceId);
            return Optional.empty();
        }
        closing.close(workspaceId);
        log.info(
                "Closed workspace after vendor-side uninstall: installationId={}, workspaceId={}",
                installationId,
                workspaceId);
        return Optional.of(workspace);
    }

    /**
     * Disconnects the installation's connection; a connection already disconnected stays.
     *
     * @return whether the workspace ends with the installation, as the records stand after the disconnect: an admin's
     *     disconnect that committed first is seen
     */
    private boolean recordUninstall(long workspaceId, long installationId) {
        boolean ends = usage.endsWorkspace(workspaceId, installationId);
        connectionService
                .findReferenced(GitHubInstallationUsage.ref(workspaceId, installationId))
                .ifPresent(connection -> connectionService.disconnectForErasure(
                        connection,
                        new ConnectionService.TransitionRequest(
                                IntegrationState.UNINSTALLED,
                                // Only the uninstall that closed the workspace may close it again on redelivery.
                                ends ? GitHubInstallationUsage.PROVIDER_UNINSTALLED : "UNUSED_INSTALLATION_REMOVED",
                                "PROVIDER",
                                IntegrationKind.GITHUB.name(),
                                GitHubInstallationUsage.correlation(installationId),
                                "GitHub reported the installation was deleted"),
                        null));
        return usage.endsWorkspace(workspaceId, installationId);
    }

    /**
     * Suspends the workspace of an installation that GitHub suspended. An uninstall closes it:
     * {@link #closeWorkspaceForInstallation(long)}.
     *
     * @return the workspace, unchanged if it is purged, or empty if no connection of the installation is active
     *     or can become active without a person
     */
    @Transactional
    public Optional<Workspace> suspendForInstallation(long installationId) {
        return changeStatus(installationId, false);
    }

    /**
     * Releases GitHub's pause of the workspace when GitHub reports the installation as active.
     *
     * @return the workspace, unchanged if it is purged, or empty if no connection of the installation is active
     *     or can become active without a person
     */
    @Transactional
    public Optional<Workspace> resumeForInstallation(long installationId) {
        return changeStatus(installationId, true);
    }

    /** The workspace that the installation applies to, locked. */
    private Optional<Workspace> lockUsing(long installationId) {
        return workspaceLocks
                .lockByInstallation(installationId)
                .filter(workspace -> usage.appliesTo(workspace.getId(), installationId));
    }

    private Optional<Workspace> changeStatus(long installationId, boolean active) {
        var workspaceOpt = workspaceLocks.lockByInstallation(installationId);
        if (workspaceOpt.isEmpty()) {
            return workspaceOpt;
        }

        Workspace workspace = workspaceOpt.get();
        if (workspace.getStatus() == Workspace.WorkspaceStatus.PURGED) {
            return Optional.of(workspace);
        }
        long workspaceId = workspace.getId();
        if (active && usage.releasesPause(workspaceId, installationId)) workspaces.resume(workspaceId);
        if (!active && usage.appliesTo(workspaceId, installationId)) workspaces.suspend(workspaceId);
        // An installation that waits for a person starts no synchronization.
        if (!usage.bindsAutomatically(workspaceId, installationId)) return Optional.empty();

        connectionService
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .ifPresent(connection -> attention.report(
                        connection.getId(),
                        workspaceId,
                        IntegrationAttentionChangedEvent.Problem.PROVIDER_SUSPENDED,
                        active));
        return Optional.of(workspace);
    }

    /**
     * Update repository selection for a given installation if provided and
     * different.
     *
     * @param installationId the GitHub App installation ID
     * @param selection      the new repository selection mode
     * @return the updated workspace, or empty if no workspace exists for the installation
     */
    @Transactional
    public Optional<Workspace> updateRepositorySelection(long installationId, RepositorySelection selection) {
        var workspaceOpt = lockUsing(installationId)
                .filter(workspace -> workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE);
        if (workspaceOpt.isEmpty() || selection == null) {
            return workspaceOpt;
        }

        Workspace workspace = workspaceOpt.get();
        workspaces.selectRepositories(workspace.getId(), selection);
        return Optional.of(workspace);
    }

    /**
     * Repeats the account name and the repository selection that GitHub lists for an installation that binds nothing.
     * An event can be lost while the workspace is paused, and an admin's suspension keeps the installation with it.
     */
    @Transactional
    public void refreshFromListing(long installationId, String login, @Nullable RepositorySelection selection) {
        lockUsing(installationId)
                .filter(workspace -> workspace.getStatus() != Workspace.WorkspaceStatus.PURGED)
                .ifPresent(workspace -> {
                    if (!isBlank(login)) workspaces.renameAccount(workspace.getId(), login);
                    if (selection != null) workspaces.selectRepositories(workspace.getId(), selection);
                });
    }

    /**
     * Handle a GitHub account rename (installation_target event).
     * Updates the workspace account login, retargets repository monitors,
     * renames tracked repositories, and rotates the provider inbox organization consumer.
     *
     * @param installationId the GitHub App installation ID
     * @param previousLogin  the previous account login (may be null)
     * @param newLogin       the new account login
     */
    @Transactional
    public void handleAccountRename(
            long installationId, @Nullable String previousLogin, String newLogin, Instant observedAt) {
        if (isBlank(newLogin)) {
            log.warn("Skipped account rename: reason=missingTargetLogin, installationId={}", installationId);
            return;
        }

        lockUsing(installationId)
                .filter(workspace -> workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE)
                .ifPresentOrElse(
                        workspace -> {
                            String oldLogin = !isBlank(previousLogin) ? previousLogin : workspace.getAccountLogin();
                            workspaces.renameAccount(workspace.getId(), newLogin);
                            if (oldLogin != null) {
                                var stale = renameTrackedRepositories(oldLogin, newLogin, observedAt);
                                retargetRepositoryMonitors(workspace, oldLogin, newLogin, stale);
                            }
                        },
                        () -> log.warn(
                                "Skipped account rename: reason=unknownInstallation, installationId={}",
                                installationId));
    }

    // Private helpers

    private void retargetRepositoryMonitors(Workspace workspace, String oldLogin, String newLogin, Set<String> stale) {
        if (workspace == null || isBlank(oldLogin) || isBlank(newLogin) || oldLogin.equalsIgnoreCase(newLogin)) {
            return;
        }

        String prefixLower = (oldLogin + "/").toLowerCase(Locale.ENGLISH);
        var existing = monitors.monitors(workspace.getId());
        existing.forEach(monitor -> {
            String current = monitor.getNameWithOwner();
            if (current == null || stale.contains(current.toLowerCase(Locale.ENGLISH))) {
                return;
            }
            String normalized = current.toLowerCase(Locale.ENGLISH);
            if (!normalized.startsWith(prefixLower)) {
                return;
            }
            int slashIndex = current.indexOf('/');
            if (slashIndex < 0) {
                return;
            }
            String suffix = current.substring(slashIndex);
            String target = newLogin + suffix;
            if (existing.stream()
                    .anyMatch(other ->
                            !other.getId().equals(monitor.getId()) && target.equals(other.getNameWithOwner()))) {
                log.warn(
                        "Skipped repository monitor rename: reason=nameHeldByAnotherMonitor, workspaceId={}, monitorId={}",
                        workspace.getId(),
                        monitor.getId());
                return;
            }
            monitorCommands.rename(workspace.getId(), monitor.getId(), target);
        });
    }

    private Set<String> renameTrackedRepositories(String oldLogin, String newLogin, Instant observedAt) {
        if (isBlank(oldLogin) || isBlank(newLogin) || oldLogin.equalsIgnoreCase(newLogin)) {
            return Set.of();
        }

        String prefix = oldLogin + "/";
        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, PersonSourceNamespace.GITHUB_DEFAULT_URL)
                .orElseThrow(() -> new IllegalStateException("IdentityProvider for GitHub not found"));
        var repositories =
                repositoryRepository.findByNameWithOwnerStartingWithIgnoreCaseAndProviderIdOrderByNativeIdAsc(
                        prefix, providerId);
        if (repositories.isEmpty()) {
            return Set.of();
        }

        Set<String> stale = new HashSet<>();
        repositories.forEach(repository -> {
            String current = repository.getNameWithOwner();
            if (current == null) {
                return;
            }
            int slashIndex = current.indexOf('/');
            if (slashIndex < 0) {
                return;
            }
            String suffix = current.substring(slashIndex);
            String path = newLogin + suffix;
            var result = observations.observe(
                    RepositoryObservationStore.providerEvent(providerId, repository.getNativeId(), observedAt),
                    Observation.metadata(Map.of("name_with_owner", path, "html_url", "https://github.com/" + path)));
            if (!result.applied()) stale.add(current.toLowerCase(Locale.ENGLISH));
        });
        return stale;
    }

    private boolean isBlank(@Nullable String value) {
        return value == null || value.isBlank();
    }
}
