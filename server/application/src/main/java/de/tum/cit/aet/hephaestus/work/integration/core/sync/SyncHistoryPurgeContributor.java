package de.tum.cit.aet.hephaestus.work.integration.core.sync;

import de.tum.cit.aet.hephaestus.work.integration.core.sync.activity.ConnectionActivityRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The history of the syncs stays after a disconnect and ends with the workspace. */
@Component
@RequiredArgsConstructor
class SyncHistoryPurgeContributor implements WorkspacePurgeContributor {
    private final SyncJobRepository jobs;
    private final ConnectionActivityRepository activity;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        jobs.deleteAllByWorkspaceId(workspaceId);
        activity.deleteAllByWorkspaceId(workspaceId);
    }
}
