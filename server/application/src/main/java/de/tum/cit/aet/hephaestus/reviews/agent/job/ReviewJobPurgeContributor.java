package de.tum.cit.aet.hephaestus.reviews.agent.job;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Deletes a purged workspace's review jobs. */
@Component
@RequiredArgsConstructor
class ReviewJobPurgeContributor implements WorkspacePurgeContributor {
    private final ReviewJobRepository jobs;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        jobs.deleteAllByWorkspaceId(workspaceId);
    }

    /** Review jobs reference agent runs, so they go before the runs' own purge. */
    @Override
    public int getOrder() {
        return -53;
    }
}
