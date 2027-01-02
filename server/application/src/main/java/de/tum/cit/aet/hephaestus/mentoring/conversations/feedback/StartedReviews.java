package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.contract.ReviewStarted;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshotQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Puts the start of a review into the news of its item, in the transaction that stores its runs. A review of earlier
 * work tells nobody.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class StartedReviews {
    private final ItemPlans plans;
    private final ReviewSnapshotQuery reviews;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(ReviewStarted event) {
        reviews.kindAndOrigin(event.workspaceId(), event.reviewId())
                .filter(review -> review.origin() != ReviewOrigin.BACKFILL)
                .ifPresent(review ->
                        plans.reviewStarted(event.workspaceId(), event.itemId(), "review started:" + event.reviewId()));
    }
}
