package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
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
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * How the workspace of a GitHub App installation follows what happens to it: the end and the suspension, which
 * Connections publishes, and the repository selection and the account rename. {@link GitHubInstallationProvisioning}
 * creates and shapes the workspace.
 */
@Component
@ConditionalOnServerRole
public class GitHubInstallationLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationLifecycle.class);

    private final WorkspaceRoots workspaces;
    private final WorkspaceClosing closing;

    private final InstallationConnections installations;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryMonitorCommands monitorCommands;
    private final RepositoryRepository repositoryRepository;
    private final RepositoryObservationStore observations;
    private final IdentityProviderLookup identityProviders;

    private final ConnectionQueries connections;

    public GitHubInstallationLifecycle(
            WorkspaceRoots workspaces,
            InstallationConnections installations,
            WorkspaceLocks workspaceLocks,
            WorkspaceRepositoryMonitors monitors,
            RepositoryMonitorCommands monitorCommands,
            RepositoryRepository repositoryRepository,
            RepositoryObservationStore observations,
            IdentityProviderLookup identityProviders,
            ConnectionQueries connections,
            WorkspaceClosing closing) {
        this.workspaces = workspaces;
        this.installations = installations;
        this.workspaceLocks = workspaceLocks;
        this.monitors = monitors;
        this.monitorCommands = monitorCommands;
        this.repositoryRepository = repositoryRepository;
        this.observations = observations;
        this.identityProviders = identityProviders;
        this.connections = connections;
        this.closing = closing;
    }

    /**
     * GitHub removed the installation that the workspace used, so the workspace closes. It stops like a suspended
     * workspace and keeps all its data: a new installation on the same organization reopens it, and an owner can still
     * delete it. The closing joins the transaction that ended the connection, before a new installation can reopen it.
     */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onRemovedAtProvider(ConnectionLifecycleEvent.RemovedAtProvider event) {
        if (event.kind() != IntegrationKind.GITHUB) return;
        closing.close(event.workspaceId());
        log.info(
                "Closed workspace after vendor-side uninstall: workspaceId={}, connectionId={}",
                event.workspaceId(),
                event.connectionId());
    }

    /** The workspace pauses while GitHub suspends the installation. An admin's own pause stays when GitHub's ends. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onSuspensionReported(ConnectionLifecycleEvent.SuspensionReported event) {
        if (event.kind() != IntegrationKind.GITHUB) return;
        if (event.suspended()) workspaces.suspend(event.workspaceId());
        else workspaces.resume(event.workspaceId());
    }

    /** GitHub's pause ends with the connection: no later report of GitHub applies to the workspace. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onDeactivated(ConnectionLifecycleEvent.Deactivated event) {
        if (event.kind() == IntegrationKind.GITHUB) workspaces.resume(event.workspaceId());
    }

    /** The active workspace whose active connection is this installation, locked. */
    private Optional<Workspace> lockActiveUsing(long installationId) {
        return installations
                .findWorkspaceId(installationId)
                .flatMap(workspaceLocks::lockActive)
                .filter(workspace -> connections
                        .findByProviderAccountId(
                                workspace.getId(), IntegrationKind.GITHUB, Long.toString(installationId))
                        .filter(connection -> connection.state() == ConnectionState.ACTIVE)
                        .isPresent());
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
        var workspaceOpt = lockActiveUsing(installationId);
        if (workspaceOpt.isEmpty() || selection == null) {
            return workspaceOpt;
        }

        Workspace workspace = workspaceOpt.get();
        workspaces.selectRepositories(workspace.getId(), selection);
        return Optional.of(workspace);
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

        lockActiveUsing(installationId)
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
