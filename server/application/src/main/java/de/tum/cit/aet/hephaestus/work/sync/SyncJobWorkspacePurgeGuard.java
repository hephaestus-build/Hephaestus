package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeBlockedException;
import java.util.EnumSet;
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
    public void verifyQuiescent(Long workspaceId) {
        // SyncRuns claims no job of a workspace that is not active, so the purge can delete one that waits there. The
        // other tools start a waiting job without that check.
        SyncRuns runs = syncRuns.getIfAvailable();
        Set<IntegrationKind> startUnchecked =
                runs == null ? EnumSet.allOf(IntegrationKind.class) : runs.kindsThatDoNotContinue();
        if (syncJobRepository.existsByWorkspaceIdAndStatusIn(workspaceId, Set.of(SyncJobStatus.RUNNING))
                || syncJobRepository.existsByWorkspaceIdAndStatusAndKindIn(
                        workspaceId, SyncJobStatus.PENDING, startUnchecked)) {
            throw new WorkspacePurgeBlockedException(
                    "This workspace has an active integration sync. Cancel the sync, wait for it to stop, then try again.");
        }
    }
}
