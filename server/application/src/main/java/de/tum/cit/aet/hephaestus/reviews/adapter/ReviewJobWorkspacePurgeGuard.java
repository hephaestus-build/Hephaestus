package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeBlockedException;
import org.springframework.stereotype.Component;

@Component
class ReviewJobWorkspacePurgeGuard implements WorkspacePurgeGuard {

    private final ReviewJobRepository agentJobRepository;

    ReviewJobWorkspacePurgeGuard(ReviewJobRepository agentJobRepository) {
        this.agentJobRepository = agentJobRepository;
    }

    @Override
    public void verifyQuiescent(Long workspaceId) {
        if (agentJobRepository.existsPurgeBlockingWork(workspaceId)) {
            throw new WorkspacePurgeBlockedException(
                    "You cannot delete this workspace while AI runs are queued, running, or waiting for feedback"
                            + " delivery. Cancel queued and running runs, wait for pending feedback delivery to finish,"
                            + " then try again.");
        }
    }
}
