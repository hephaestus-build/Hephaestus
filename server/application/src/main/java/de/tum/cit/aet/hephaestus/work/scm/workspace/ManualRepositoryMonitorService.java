package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab.GitLabManualRepositoryMonitor;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import java.util.Objects;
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
    private final ActiveConnections sources;
    private final TransactionTemplate transactionTemplate;
    private final WorkspaceScopeFilter scopeFilter;

    public RepositoryToMonitor add(SyncedWorkspace workspace, String nameWithOwner) {
        String slug = workspace.slug();

        Long workspaceId = workspace.id();
        ActiveConnection source =
                sources.findActive(workspaceId).orElseThrow(() -> new RepositoryProviderNotConnectedException(slug));
        if (IntegrationKind.GITLAB.equals(source.kind())) {
            return gitLab.add(workspace, nameWithOwner);
        }

        if (scopeFilter.refusesNew(nameWithOwner, null)) {
            throw new RepositoryExcludedFromWorkspacesException(nameWithOwner);
        }

        requireToken(source, slug);
        // GitHub is asked only on github.com; a token for another server is never sent there to vouch for it.
        if (!GITHUB_SERVER_URL.equals(source.serverUrl())) {
            throw new RepositoryOriginNotSupportedException(slug);
        }
        if (monitors.monitorsPath(workspaceId, source.connectionId(), nameWithOwner)) {
            throw new RepositoryAlreadyMonitoredException(nameWithOwner);
        }
        RepositoryIdentity reported = grants.confirmWithOwnCredential(IntegrationKind.GITHUB, workspace, nameWithOwner);
        RepositoryToMonitor monitor = transactionTemplate.execute(status -> {
            // Disconnect and credential changes take this same lock; decide from the configuration they committed.
            var current =
                    grants.lockAnsweringConnection(workspaceId, IntegrationKind.GITHUB, source.connectionId(), slug);
            ActiveConnection currentSource = sources.findActive(workspaceId, IntegrationKind.GITHUB)
                    .orElseThrow(() -> new RepositoryProviderNotConnectedException(slug));
            requireToken(currentSource, slug);
            if (scopeFilter.refusesNew(nameWithOwner, null)
                    || scopeFilter.refusesNew(reported.fullPath(), reported.nativeId())) {
                throw new RepositoryExcludedFromWorkspacesException(nameWithOwner);
            }
            // A new token or a reconnect keeps the row; only its version shows that GitHub answered an earlier one.
            if (!current.fencingToken().equals(source.fencingToken()) || current.version() != source.version()) {
                throw new RepositorySelectionChangedException();
            }
            if (monitors.monitorsPath(workspaceId, source.connectionId(), nameWithOwner)) {
                throw new RepositoryAlreadyMonitoredException(nameWithOwner);
            }
            if (monitors.monitorOf(workspaceId, source.connectionId(), reported.nativeId())
                    .isPresent()) {
                throw new RepositoryAlreadyMonitoredException(nameWithOwner);
            }
            // The ID that GitHub named, because the mirror at this path can be missing or be another repository. The
            // sync that follows creates the mirror.
            return grants.grant(workspaceId, source.connectionId(), nameWithOwner, reported.nativeId());
        });
        return Objects.requireNonNull(monitor);
    }

    /** Only a workspace on a personal access token adds repositories itself. */
    private static void requireToken(ActiveConnection source, String slug) {
        if (source.authMode() != AuthMode.ACCESS_TOKEN) throw new RepositoryManagementNotAllowedException(slug);
    }
}
