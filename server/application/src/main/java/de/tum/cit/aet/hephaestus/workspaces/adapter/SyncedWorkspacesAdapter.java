package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class SyncedWorkspacesAdapter implements SyncedWorkspaces {

    private static final Logger log = LoggerFactory.getLogger(SyncedWorkspacesAdapter.class);

    private final WorkspaceRepository workspaces;

    @Override
    @Transactional(readOnly = true)
    public Optional<Workspace> find(long workspaceId) {
        return workspaces.findById(workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Workspace> teams() {
        return workspaces.findAllByKind(WorkspaceKind.TEAM);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> idByAccountLogin(String accountLogin) {
        return workspaces.findByAccountLoginIgnoreCase(accountLogin).map(Workspace::getId);
    }

    @Override
    @Transactional
    public void recordSynced(long workspaceId, Part part, Instant syncedAt) {
        var found = workspaces.findById(workspaceId);
        if (found.isEmpty()) {
            log.warn(
                    "Failed to update workspace sync timestamp: reason=workspaceNotFound, workspaceId={}, part={}",
                    workspaceId,
                    part);
            return;
        }
        var workspace = found.get();
        switch (part) {
            case USERS -> workspace.setUsersSyncedAt(syncedAt);
            case TEAMS -> workspace.setTeamsSyncedAt(syncedAt);
            case ISSUE_TYPES -> workspace.setIssueTypesSyncedAt(syncedAt);
            case ISSUE_DEPENDENCIES -> workspace.setIssueDependenciesSyncedAt(syncedAt);
            case SUB_ISSUES -> workspace.setSubIssuesSyncedAt(syncedAt);
        }
        workspaces.save(workspace);
    }
}
