package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.workflows.spi.ReviewJobCancellation;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ReviewJobCancellationAdapter implements ReviewJobCancellation {
    private final ReviewJobLifecycleService lifecycle;

    @Override
    public void cancel(long workspaceId, UUID jobId) {
        lifecycle.cancelIfActive(workspaceId, jobId, ReviewJobCancellationReason.CANCELLED_BY_REQUESTER);
    }
}
