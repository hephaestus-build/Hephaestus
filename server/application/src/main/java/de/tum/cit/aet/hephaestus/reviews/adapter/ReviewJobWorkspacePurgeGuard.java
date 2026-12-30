package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeGuard;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class ReviewJobWorkspacePurgeGuard implements WorkspacePurgeGuard {

    private final ReviewJobRepository agentJobRepository;

    ReviewJobWorkspacePurgeGuard(ReviewJobRepository agentJobRepository) {
        this.agentJobRepository = agentJobRepository;
    }

    @Override
    public Optional<String> reasonToWait(long workspaceId) {
        if (agentJobRepository.existsPurgeBlockingWork(workspaceId)) {
            return Optional.of(
                    "You cannot delete this workspace while AI runs are queued, running, or waiting for feedback"
                            + " delivery. Cancel queued and running runs, wait for pending feedback delivery to finish,"
                            + " then try again.");
        }
        return Optional.empty();
    }
}
