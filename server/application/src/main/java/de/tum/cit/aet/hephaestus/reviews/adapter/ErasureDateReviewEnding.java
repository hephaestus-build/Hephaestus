package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceWorkEnding;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cancels every review that {@link ReviewJobWorkspacePurgeGuard} waits for, whatever kind of work it reads. The end of a
 * connection cancels only the reviews of its own work ({@link ConnectionResultErasure}).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ErasureDateReviewEnding implements WorkspaceWorkEnding {
    private final PracticesPrivacyRepository rows;
    private final ReviewTermination termination;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void endWork(long workspaceId) {
        for (var review : rows.reviewsWithOpenJob(workspaceId))
            if (!termination.cancel(workspaceId, review)) termination.stopResumed(workspaceId, review);
    }
}
