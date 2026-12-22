package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobOutputs;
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
    public int clearSettled(long workspaceId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return 0;
        var ids = reviewIds.toArray(UUID[]::new);
        return jobs.clearSettledOutputs(workspaceId, ids) + bases.deleteOfSettledJobs(workspaceId, ids);
    }
}
