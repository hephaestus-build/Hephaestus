package de.tum.cit.aet.hephaestus.work.integrations.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryObservationStore.Observation;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** How the workspace of a GitHub App installation follows a rename of the account. */
@Component
@ConditionalOnServerRole
public class GitHubInstallationLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationLifecycle.class);

    private final WorkspaceRoots workspaces;

    private final RecordedConnections recorded;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryMonitorCommands monitorCommands;
    private final RepositoryRepository repositoryRepository;
    private final RepositoryObservationStore observations;
    private final IdentityProviderLookup identityProviders;

    private final ActiveConnections connections;
    private final InstallationConnections installations;

    public GitHubInstallationLifecycle(
            WorkspaceRoots workspaces,
            RecordedConnections recorded,
            WorkspaceLocks workspaceLocks,
            WorkspaceRepositoryMonitors monitors,
            RepositoryMonitorCommands monitorCommands,
            RepositoryRepository repositoryRepository,
            RepositoryObservationStore observations,
            IdentityProviderLookup identityProviders,
            ActiveConnections connections,
            InstallationConnections installations) {
        this.workspaces = workspaces;
        this.recorded = recorded;
        this.workspaceLocks = workspaceLocks;
        this.monitors = monitors;
        this.monitorCommands = monitorCommands;
        this.repositoryRepository = repositoryRepository;
        this.observations = observations;
        this.identityProviders = identityProviders;
        this.connections = connections;
        this.installations = installations;
    }

    /** A suspended workspace can still receive a rename. A closed or purged one has no active installation. */
    @Transactional
    public boolean handleAccountRename(
            long installationId, long accountId, @Nullable String previousLogin, String newLogin, Instant observedAt) {
        if (accountId <= 0 || isBlank(newLogin)) return false;
        SyncedWorkspace workspace = recorded.findInstallationWorkspaceId(installationId)
                .flatMap(workspaceLocks::lock)
                .orElse(null);
        if (workspace == null) return false;
        ActiveConnection source = DataAccessUtils.optionalResult(connections.activeSources(workspace.id()).stream()
                        .filter(c -> IntegrationKind.GITHUB.equals(c.kind()))
                        .filter(c -> c.isAt(PersonSourceNamespace.GITHUB_DEFAULT_URL))
                        .filter(c -> InstallationFacts.installationOf(c)
                                .filter(id -> id == installationId)
                                .isPresent()))
                .orElse(null);
        if (source == null
                || !installations.renameInstallation(
                        workspace.id(), source.fencingToken(), accountId, previousLogin, newLogin)) {
            return false;
        }
        String oldLogin = !isBlank(previousLogin) ? previousLogin : source.accountPath();
        workspaces.renameAccount(workspace.id(), source.connectionId(), newLogin);
        if (oldLogin != null) {
            var stale = renameTrackedRepositories(oldLogin, newLogin, observedAt);
            retargetRepositoryMonitors(workspace, source.connectionId(), oldLogin, newLogin, stale);
        }
        return true;
    }

    // Private helpers

    private void retargetRepositoryMonitors(
            SyncedWorkspace workspace, long connectionId, String oldLogin, String newLogin, Set<String> stale) {
        if (isBlank(oldLogin) || isBlank(newLogin) || oldLogin.equalsIgnoreCase(newLogin)) {
            return;
        }

        String prefixLower = (oldLogin + "/").toLowerCase(Locale.ENGLISH);
        var existing = monitors.monitors(workspace.id()).stream()
                .filter(monitor -> monitor.getConnectionId() == connectionId)
                .toList();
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
                    .anyMatch(other -> !other.getId().equals(monitor.getId())
                            && target.equalsIgnoreCase(other.getNameWithOwner()))) {
                log.warn(
                        "Skipped repository monitor rename: reason=nameHeldByAnotherMonitor, workspaceId={},"
                                + " monitorId={}",
                        workspace.id(),
                        monitor.getId());
                return;
            }
            monitorCommands.rename(workspace.id(), monitor.getId(), target);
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
