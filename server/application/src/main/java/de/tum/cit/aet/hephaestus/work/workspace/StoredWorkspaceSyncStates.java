package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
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
    public Times times(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        return states.findTimes(workspaceId).orElse(Times.NEVER);
    }

    @Override
    @Transactional
    public void recordSynced(long workspaceId, Part part, Instant syncedAt) {
        // The purge keeps the row of the workspace, so without this lock a late sync could store a state after it.
        // Two jobs can already share the row. Neither may upgrade that lock while the other still holds it.
        if (!workspaces.holdActive(workspaceId)) {
            log.warn("Skipped sync time: reason=workspaceInactive, workspaceId={}, part={}", workspaceId, part);
            return;
        }
        owners.ofWorkspaceJob(workspaceId);
        states.recordSynced(
                workspaceId,
                part == Part.TEAMS ? syncedAt : null,
                part == Part.ISSUE_TYPES ? syncedAt : null,
                part == Part.ISSUE_DEPENDENCIES ? syncedAt : null,
                part == Part.SUB_ISSUES ? syncedAt : null);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean anyAwaitsTeamSync(Collection<Long> workspaceIds, Instant since) {
        return states.anyAwaitsTeamSync(workspaceIds.toArray(Long[]::new), since);
    }

    /** The purge keeps the row of the workspace, so no foreign key removes its state. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteBoundRows(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        states.deleteAllByWorkspaceId(workspaceId);
    }
}
