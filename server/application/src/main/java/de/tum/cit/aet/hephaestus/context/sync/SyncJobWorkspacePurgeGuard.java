package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeGuard;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SyncJobWorkspacePurgeGuard implements WorkspacePurgeGuard {

    private final SyncJobRepository syncJobRepository;

    @Override
    public Optional<String> reasonToWait(long workspaceId) {
        // A claim must lock the active workspace first. A job that still waits cannot start during the purge.
        if (syncJobRepository.existsByWorkspaceIdAndStatusIn(workspaceId, Set.of(SyncJobStatus.RUNNING))) {
            return Optional.of(
                    "This workspace has an active integration sync. Cancel the sync, wait for it to stop, then try again.");
        }
        return Optional.empty();
    }
}
