package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeBlockedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeGuard;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class SyncJobWorkspacePurgeGuard implements WorkspacePurgeGuard {

    private final SyncJobRepository syncJobRepository;

    SyncJobWorkspacePurgeGuard(SyncJobRepository syncJobRepository) {
        this.syncJobRepository = syncJobRepository;
    }

    @Override
    public void verifyQuiescent(Long workspaceId) {
        // A job that waits stores nothing, and the purge deletes it. No server claims it for a workspace that is
        // paused.
        if (syncJobRepository.existsByWorkspaceIdAndStatusIn(workspaceId, Set.of(SyncJobStatus.RUNNING))) {
            throw new WorkspacePurgeBlockedException(
                    "This workspace has an active integration sync. Cancel the sync, wait for it to stop, then try again.");
        }
    }
}
