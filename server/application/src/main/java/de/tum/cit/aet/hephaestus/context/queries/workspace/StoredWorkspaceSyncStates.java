package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Row security shows a state only to its workspace. Each method for one workspace binds it itself, so a caller that
 * forgot to bind it never reads "it follows every project". The question about several workspaces goes to a function of
 * the database that answers only yes or no.
 */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class StoredWorkspaceSyncStates implements WorkspaceSyncStates, WorkspaceBoundPurge {
    private static final Logger log = LoggerFactory.getLogger(StoredWorkspaceSyncStates.class);

    private final WorkspaceSyncStateRepository states;
    private final WorkspaceLocks workspaces;
    private final OwnerScope owners;
    private final ActiveConnections sources;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;

    @Override
    @Transactional(readOnly = true)
    public boolean followsSelectedOnly(long workspaceId, long connectionId) {
        owners.ofWorkspaceJob(workspaceId);
        return states.findSelection(workspaceId, connectionId)
                .filter(RepositorySelection.SELECTED::equals)
                .isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void select(long workspaceId, long connectionId, RepositorySelection selection) {
        owners.ofWorkspaceJob(workspaceId);
        states.select(workspaceId, connectionId, selection.name());
    }

    @Override
    @Transactional(readOnly = true)
    public Times times(long workspaceId, ConnectionFencingToken source) {
        SyncRunFence.requireSource(workspaceId, source);
        owners.ofWorkspaceJob(workspaceId);
        var times = states.findTimes(workspaceId, source.connectionId()).orElse(Times.NEVER);
        if (!sources.isCurrent(workspaceId, source)) throw new ConnectionEndedException(workspaceId);
        return times;
    }

    @Override
    @Transactional
    public void recordSynced(long workspaceId, ConnectionFencingToken source, Part part, Instant syncedAt) {
        SyncRunFence.requireSource(workspaceId, source);
        // The purge keeps the row of the workspace, so without this lock a late sync could store a state after it.
        // Two jobs can already share the row. Neither may upgrade that lock while the other still holds it.
        if (!workspaces.holdActive(workspaceId)) {
            log.warn("Skipped sync time: reason=workspaceInactive, workspaceId={}, part={}", workspaceId, part);
            return;
        }
        if (!locks.share(workspaceId, source) || !sources.isCurrent(workspaceId, source))
            throw new ConnectionEndedException(workspaceId);
        fence.check();
        owners.ofWorkspaceJob(workspaceId);
        int changed = states.recordSynced(
                workspaceId,
                source.connectionId(),
                part == Part.TEAMS ? syncedAt : null,
                part == Part.ISSUE_TYPES ? syncedAt : null,
                part == Part.ISSUE_DEPENDENCIES ? syncedAt : null,
                part == Part.SUB_ISSUES ? syncedAt : null);
        if (changed != 1) throw new ConnectionEndedException(workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean anyAwaitsTeamSync(Collection<Long> workspaceIds, long serverId, Instant since) {
        return states.anyAwaitsTeamSync(workspaceIds.toArray(Long[]::new), serverId, since);
    }

    /** The purge keeps the row of the workspace, so no foreign key removes its state. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteBoundRows(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        states.deleteAllByWorkspaceId(workspaceId);
    }
}
