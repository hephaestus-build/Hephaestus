package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ManualMonitorGrants;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ManualRepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryExcludedFromWorkspacesException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryManagementNotAllowedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryOriginNotSupportedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositorySelectionChangedException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Confirms a manual repository addition with the workspace's own token. */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Coordinates workspace repository mapping grants against their own provider authority")
public class GitHubManualRepositoryMonitor implements ManualRepositoryMonitor {
    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final ManualMonitorGrants grants;
    private final RepositoryMonitors monitors;
    private final TransactionTemplate transactionTemplate;
    private final WorkspaceScopeFilter scopeFilter;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public RepositoryMonitor add(
            SyncedWorkspace workspace, ActiveConnection source, String nameWithOwner, @Nullable Long expectedNativeId) {
        String slug = workspace.slug();
        Long workspaceId = workspace.id();
        if (scopeFilter.refusesNew(nameWithOwner, null, source)) {
            throw new RepositoryExcludedFromWorkspacesException(nameWithOwner);
        }

        requireToken(source, slug);
        // GitHub is asked only on github.com; a token for another server is never sent there to vouch for it.
        if (!GITHUB_SERVER_URL.equals(source.serverUrl())) {
            throw new RepositoryOriginNotSupportedException(slug);
        }
        if (monitors.findAt(workspaceId, source.connectionId(), nameWithOwner).isPresent()) {
            throw new RepositoryAlreadyMonitoredException(nameWithOwner);
        }
        RepositoryIdentity reported =
                grants.confirmWithOwnCredential(source.fencingToken(), workspace, nameWithOwner, expectedNativeId);
        RepositoryMonitor monitor = transactionTemplate.execute(status -> {
            // Disconnect and credential changes take this same lock; decide from the configuration they committed.
            var current = grants.lockAnsweringConnection(workspaceId, source.fencingToken());
            if (scopeFilter.refusesNew(nameWithOwner, null, source)
                    || scopeFilter.refusesNew(reported.fullPath(), reported.nativeId(), source)) {
                throw new RepositoryExcludedFromWorkspacesException(nameWithOwner);
            }
            if (current.version() != source.version()) {
                throw new RepositorySelectionChangedException();
            }
            if (monitors.findAt(workspaceId, source.connectionId(), nameWithOwner)
                    .isPresent()) {
                throw new RepositoryAlreadyMonitoredException(nameWithOwner);
            }
            if (monitors.find(workspaceId, source.connectionId(), reported.nativeId())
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
