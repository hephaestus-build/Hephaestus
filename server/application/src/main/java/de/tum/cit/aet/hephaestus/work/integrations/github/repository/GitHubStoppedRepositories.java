package de.tum.cit.aet.hephaestus.work.integrations.github.repository;

import de.tum.cit.aet.hephaestus.work.spi.StoppedRepositories;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Row security shows a stop only to its workspace. Each method binds that workspace itself, so a caller that forgot to
 * bind it never reads "nothing is stopped".
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class GitHubStoppedRepositories implements StoppedRepositories, WorkspaceBoundPurge {
    private final StoppedRepositoryRepository repositories;

    @Override
    @Transactional(readOnly = true)
    public Set<Long> stopped(long workspaceId, long connectionId) {
        return repositories.findStopped(workspaceId, connectionId);
    }

    /** The purge keeps the row of the workspace, so no foreign key removes its stops. */
    @Override
    public void deleteBoundRows(long workspaceId) {
        repositories.deleteAllByWorkspaceId(workspaceId);
    }
}
