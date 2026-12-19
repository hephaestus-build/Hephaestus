package de.tum.cit.aet.hephaestus.reviews.agent.adapter;

import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeBlockedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeGuard;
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
