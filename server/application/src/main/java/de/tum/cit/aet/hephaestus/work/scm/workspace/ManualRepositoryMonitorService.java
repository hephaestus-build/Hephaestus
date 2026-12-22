package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.connection.GitHubSource;
import de.tum.cit.aet.hephaestus.connections.provider.RepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab.GitLabManualRepositoryMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryMonitors;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Confirms manual Adds with the workspace's credential before granting a monitor in a fresh connection transaction.
 * GitHub's path is here; {@code GitLabManualRepositoryMonitor} owns GitLab's.
 */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Coordinates workspace repository mapping grants against their own provider authority")
public class ManualRepositoryMonitorService {
    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final ManualMonitorGrants grants;
    private final GitLabManualRepositoryMonitor gitLab;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryRepository repositoryRepository;
    private final IdentityProviderLookup identityProviders;
    private final ConnectionQueries.ActiveSources activeSources;
    private final ConnectionQueries connectionQueries;
    private final ConnectionSources sources;
    private final TransactionTemplate transactionTemplate;
    private final WorkspaceScopeFilter scopeFilter;

    public RepositoryToMonitor add(Workspace workspace, String nameWithOwner) {
        String slug = workspace.getWorkspaceSlug();

        IntegrationKind kind = activeSources
                .findActiveProviderKind(workspace.getId())
                .orElseThrow(() -> new RepositoryProviderNotConnectedException(slug));
        if (kind == IntegrationKind.GITLAB) {
            return gitLab.add(workspace, nameWithOwner);
        }

        if (scopeFilter.isExcluded(nameWithOwner)) {
            throw new RepositoryExcludedFromWorkspacesException(nameWithOwner);
        }

        Long workspaceId = workspace.getId();
        var connection = connectionQueries
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .orElseThrow(() -> new RepositoryProviderNotConnectedException(slug));
        // Read after the version: a change between the two reads moves the version that the write compares.
        GitHubSource source = tokenSource(workspaceId, slug);
        // GitHub is asked only on github.com; a token for another server is never sent there to vouch for it.
        if (PersonSourceNamespace.from(IntegrationKind.GITHUB.name(), source.serverUrl())
                .filter(namespace -> GITHUB_SERVER_URL.equals(namespace.serverUrl()))
                .isEmpty()) {
            throw new RepositoryOriginNotSupportedException(slug);
        }
        if (monitors.monitorsPath(workspaceId, nameWithOwner)) {
            throw new RepositoryAlreadyMonitoredException(nameWithOwner);
        }
        RepositoryIdentityLookup.RepositoryIdentity reported =
                grants.confirmWithOwnCredential(IntegrationKind.GITHUB, workspace, nameWithOwner);
        RepositoryToMonitor monitor = transactionTemplate.execute(status -> {
            // Disconnect and credential changes take this same lock; decide from the configuration they committed.
            var current = grants.lockAnsweringConnection(workspaceId, IntegrationKind.GITHUB, connection.id(), slug);
            GitHubSource currentSource = tokenSource(workspaceId, slug);
            if (scopeFilter.isExcluded(nameWithOwner) || scopeFilter.isExcluded(reported.fullPath())) {
                throw new RepositoryExcludedFromWorkspacesException(nameWithOwner);
            }
            // A new token or a reconnect keeps the row; only its version shows that GitHub answered an earlier one.
            if (current.version() != connection.version()) {
                throw new RepositorySelectionChangedException();
            }
            if (monitors.monitorsPath(workspaceId, nameWithOwner)) {
                throw new RepositoryAlreadyMonitoredException(nameWithOwner);
            }
            Long providerId = sourceProviderId(currentSource)
                    .orElseThrow(() -> new RepositoryProviderNotConnectedException(slug));
            // The mirror at this path is another repository unless GitHub named this one to the token.
            Repository repository = repositoryRepository
                    .findByNameWithOwnerAndProviderId(nameWithOwner, providerId)
                    .filter(mirrored -> Objects.equals(mirrored.getNativeId(), reported.nativeId()))
                    .orElseThrow(() -> new EntityNotFoundException("Repository", nameWithOwner));
            if (monitors.monitorOf(workspaceId, repository.getNativeId()).isPresent()) {
                throw new RepositoryAlreadyMonitoredException(nameWithOwner);
            }
            return grants.grant(workspaceId, nameWithOwner, repository.getNativeId());
        });
        return Objects.requireNonNull(monitor);
    }

    /** Only a workspace on a personal access token adds repositories itself. */
    private GitHubSource tokenSource(long workspaceId, String slug) {
        return sources.findActiveGitHub(workspaceId)
                .filter(source -> source.authMode() == AuthMode.PERSONAL_ACCESS_TOKEN)
                .orElseThrow(() -> new RepositoryManagementNotAllowedException(slug));
    }

    private Optional<Long> sourceProviderId(GitHubSource source) {
        return PersonSourceNamespace.from(IntegrationKind.GITHUB.name(), source.serverUrl())
                .flatMap(namespace -> identityProviders.findId(IdentityProviderType.GITHUB, namespace.serverUrl()));
    }
}
