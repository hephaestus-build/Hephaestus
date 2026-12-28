package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Limits how many trials of one workspace run at once. The others wait in the queue. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TrialStarts {
    private final ReviewRepository reviews;
    private final PracticeTrialProperties trials;

    /**
     * Whether the queued trial must wait. The caller starts it in the same transaction: the lock keeps a second server
     * from a start of its own until that start commits.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean mustWait(long workspaceId, UUID reviewId) {
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId).orElse(null);
        if (review == null || review.getKind() != ReviewKind.TRIAL || review.getStatus() != ReviewStatus.QUEUED)
            return false;
        return !reviews.tryHoldTrialStart(workspaceId)
                || reviews.countByWorkspaceIdAndKindAndStatusIn(
                                workspaceId, ReviewKind.TRIAL, List.of(ReviewStatus.RUNNING))
                        >= trials.maxActive();
    }
}
