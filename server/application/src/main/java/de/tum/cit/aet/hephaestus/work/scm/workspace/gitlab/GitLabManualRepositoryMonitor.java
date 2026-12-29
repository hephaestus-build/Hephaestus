package de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ManualMonitorGrants;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryProviderNotConnectedException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositorySelectionChangedException;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A manual Add on a GitLab workspace. GitLab is asked outside any transaction; the write holds the connection
 * lifecycle lock and refuses when the connection that answered changed meanwhile. A renamed project must not acquire
 * a second monitor. No exclusion check: a GitLab project on the private repository's path is another repository.
 */
@Component
@RequiredArgsConstructor
@WorkspaceAgnostic("Coordinates workspace repository mapping grants against their own provider authority")
public class GitLabManualRepositoryMonitor {
    private final ManualMonitorGrants grants;
    private final WorkspaceRepositoryMonitors monitors;
    private final ActiveConnections sources;
    private final ActiveGitLabStops stops;
    private final GitLabRepositorySelectionService selection;
    private final TransactionTemplate transactionTemplate;

    public RepositoryToMonitor add(SyncedWorkspace workspace, String nameWithOwner) {
        Long workspaceId = workspace.id();
        ActiveConnection source = sources.findActive(workspaceId, IntegrationKind.GITLAB)
                .orElseThrow(() -> new RepositoryProviderNotConnectedException(workspace.slug()));
        var stoppedBefore = stops.find(workspaceId);
        boolean selected =
                selection.storedSelection(workspaceId, source.connectionId()) == RepositorySelection.SELECTED;
        if (monitors.monitorsPath(workspaceId, source.connectionId(), nameWithOwner)) {
            throw new RepositoryAlreadyMonitoredException(nameWithOwner);
        }
        // Resolve an explicit Add against GitLab before taking the write lock. The id always comes from GitLab: a path
        // alone cannot tell which excluded project it is or whether it was reused, and a mirror another workspace
        // recorded at this path names a project without granting it to this one.
        long nativeId = grants.confirmWithOwnCredential(IntegrationKind.GITLAB, workspace, nameWithOwner)
                .nativeId();
        RepositoryToMonitor monitor = transactionTemplate.execute(status -> {
            var current = grants.lockAnsweringConnection(
                    workspaceId, IntegrationKind.GITLAB, source.connectionId(), workspace.slug());
            if (sources.findActive(workspaceId, IntegrationKind.GITLAB)
                    .filter(now -> now.serverUrl().equals(source.serverUrl()))
                    .isEmpty()) {
                throw new RepositoryProviderNotConnectedException(workspace.slug());
            }
            if (!selected
                    && selection.storedSelection(workspaceId, source.connectionId()) == RepositorySelection.SELECTED) {
                throw new RepositorySelectionChangedException();
            }
            // A new token or a reconnect keeps the row; only its version shows that GitLab answered an earlier one.
            if (!current.fencingToken().equals(source.fencingToken()) || current.version() != source.version()) {
                throw new RepositorySelectionChangedException();
            }
            // A Stop of this project that committed while GitLab answered is the later choice. This comparison misses
            // one case: the project was stopped without a receipt, and meanwhile someone added it, stopped it again
            // and removed its kept work. That leaves an equal stop.
            if (!stops.find(workspaceId)
                    .flatMap(now -> now.stop(nativeId))
                    .equals(stoppedBefore.flatMap(before -> before.stop(nativeId)))) {
                throw new RepositorySelectionChangedException();
            }
            if (!stops.include(workspaceId, nativeId)) {
                throw new RepositoryProviderNotConnectedException(workspace.slug());
            }
            if (monitors.monitorsPath(workspaceId, source.connectionId(), nameWithOwner)
                    || !monitors.monitorsOf(workspaceId, source.connectionId(), nativeId)
                            .isEmpty()) {
                throw new RepositoryAlreadyMonitoredException(nameWithOwner);
            }
            return grants.grant(workspaceId, source.connectionId(), nameWithOwner, nativeId);
        });
        return Objects.requireNonNull(monitor);
    }
}
