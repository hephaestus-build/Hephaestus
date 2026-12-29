package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeGuard;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SyncJobWorkspacePurgeGuard implements WorkspacePurgeGuard {

    private final SyncJobRepository syncJobRepository;

    /** Absent without the server role. */
    private final ObjectProvider<SyncRuns> syncRuns;

    @Override
    public Optional<String> reasonToWait(long workspaceId) {
        // SyncRuns claims no job of a workspace that is not active, so the purge can delete one that waits there. The
        // other tools start a waiting job without that check.
        SyncRuns runs = syncRuns.getIfAvailable();
        var blocked =
                runs == null ? Set.of(SyncJobStatus.RUNNING, SyncJobStatus.PENDING) : Set.of(SyncJobStatus.RUNNING);
        if (syncJobRepository.existsByWorkspaceIdAndStatusIn(workspaceId, blocked)
                || (runs != null
                        && syncJobRepository.existsByWorkspaceIdAndStatusAndKindIn(
                                workspaceId, SyncJobStatus.PENDING, runs.kindsThatDoNotContinue()))) {
            return Optional.of(
                    "This workspace has an active integration sync. Cancel the sync, wait for it to stop, then try again.");
        }
        return Optional.empty();
    }
}
