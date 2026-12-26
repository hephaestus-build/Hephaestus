package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewJobSettlement;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewJobSettlementAdapter implements ReviewJobSettlement {
    private final ReviewJobCompletionService completion;

    @Override
    public void settleBeforeRemoval(long workspaceId, UUID reviewId, UUID jobId) {
        completion.settleBeforeRemoval(workspaceId, reviewId, jobId);
    }
}
