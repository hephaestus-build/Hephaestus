package de.tum.cit.aet.hephaestus.reviews.agent.adapter;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.ReviewJobCancellation;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobLifecycleService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ReviewJobCancellationAdapter implements ReviewJobCancellation {
    private final ReviewJobLifecycleService lifecycle;

    @Override
    public void cancel(long workspaceId, UUID jobId) {
        lifecycle.cancel(workspaceId, jobId);
    }
}
