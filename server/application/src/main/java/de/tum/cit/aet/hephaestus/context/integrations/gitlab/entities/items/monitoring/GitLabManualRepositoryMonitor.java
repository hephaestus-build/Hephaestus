package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ManualMonitorGrants;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ManualRepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryExcludedFromWorkspacesException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryProviderNotConnectedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositorySelectionChangedException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A manual Add on a GitLab workspace. GitLab is asked outside any transaction; the write holds the connection
 * lifecycle lock and refuses when the connection that answered changed meanwhile. A renamed project must not acquire
 * a second monitor.
 */
@Component
@RequiredArgsConstructor
@WorkspaceAgnostic("Coordinates workspace repository mapping grants against their own provider authority")
public class GitLabManualRepositoryMonitor implements ManualRepositoryMonitor {
    private final ManualMonitorGrants grants;
    private final WorkspaceScopeFilter scope;
    private final ConnectedProjectRepository connected;
    private final ActiveGitLabStops stops;
    private final GitLabRepositorySelectionService selection;
    private final TransactionTemplate transactionTemplate;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /** @param expectedNativeId the project that must be at the path, or null for any */
    @Override
    public RepositoryMonitor add(
            SyncedWorkspace workspace, ActiveConnection source, String nameWithOwner, @Nullable Long expectedNativeId) {
        Long workspaceId = workspace.id();
        var stoppedBefore = stops.find(workspaceId, source.connectionId());
        boolean selected =
                selection.storedSelection(workspaceId, source.connectionId()) == RepositorySelection.SELECTED;
        if (connectsPath(workspaceId, source, nameWithOwner)) {
            throw new RepositoryAlreadyMonitoredException(nameWithOwner);
        }
        // Resolve an explicit Add against GitLab before taking the write lock. The id always comes from GitLab: a path
        // alone cannot tell which excluded project it is or whether it was reused, and a mirror another workspace
        // recorded at this path names a project without granting it to this one.
        long nativeId = grants.confirmWithOwnCredential(
                        source.fencingToken(), workspace, nameWithOwner, expectedNativeId)
                .nativeId();
        RepositoryMonitor monitor = transactionTemplate.execute(status -> {
            var current = grants.lockAnsweringConnection(workspaceId, source.fencingToken());
            if (scope.refusesNew(nameWithOwner, nativeId, source)) {
                throw new RepositoryExcludedFromWorkspacesException(nameWithOwner);
            }
            if (!selected
                    && selection.storedSelection(workspaceId, source.connectionId()) == RepositorySelection.SELECTED) {
                throw new RepositorySelectionChangedException();
            }
            if (current.version() != source.version()) {
                throw new RepositorySelectionChangedException();
            }
            // A Stop of this project that committed while GitLab answered is the later choice. This comparison misses
            // one case: the project was stopped without a receipt, and meanwhile someone added it, stopped it again
            // and removed its kept work. That leaves an equal stop.
            if (!stops.find(workspaceId, source.connectionId())
                    .flatMap(now -> now.stop(nativeId))
                    .equals(stoppedBefore.flatMap(before -> before.stop(nativeId)))) {
                throw new RepositorySelectionChangedException();
            }
            if (!stops.include(workspaceId, source.connectionId(), nativeId)) {
                throw new RepositoryProviderNotConnectedException(workspace.slug());
            }
            if (connectsPath(workspaceId, source, nameWithOwner)
                    || connected.existsByWorkspaceIdAndConnectionIdAndNativeId(
                            workspaceId, source.connectionId(), nativeId)) {
                throw new RepositoryAlreadyMonitoredException(nameWithOwner);
            }
            return grants.grant(workspaceId, source.connectionId(), nameWithOwner, nativeId);
        });
        return Objects.requireNonNull(monitor);
    }

    private boolean connectsPath(long workspaceId, ActiveConnection source, String path) {
        return connected
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(
                        workspaceId, source.connectionId(), path)
                .isPresent();
    }
}
