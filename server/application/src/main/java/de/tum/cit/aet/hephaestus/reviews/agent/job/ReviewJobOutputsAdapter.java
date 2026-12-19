package de.tum.cit.aet.hephaestus.reviews.agent.job;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewJobOutputs;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewJobOutputsAdapter implements ReviewJobOutputs {
    private final ReviewJobRepository jobs;
    private final ReviewCompositionBasisRepository bases;

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> reviewsHoldingOutput(long workspaceId, Collection<UUID> reviewIds) {
        return reviewIds.isEmpty() ? Set.of() : Set.copyOf(jobs.findReviewsHoldingOutput(workspaceId, reviewIds));
    }

    @Override
    @Transactional
    public int clearSettled(long workspaceId, UUID reviewId) {
        return jobs.clearSettledOutputs(workspaceId, reviewId) + bases.deleteOfSettledJobs(workspaceId, reviewId);
    }
}
