package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ApprovedBoardReviews;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ApprovedBoardReviewsService implements ApprovedBoardReviews {
    private final ReviewRepository reviews;
    private final ProductItemQuery items;

    @Override
    public Optional<BoardReview> hold(long workspaceId, UUID reviewId) {
        return reviews.lockByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(review -> isApproved(workspaceId, reviewId))
                .map(review -> new BoardReview(
                        review.getRequestedById(),
                        items.submissionId(workspaceId, review.getItemId()).orElse(null)));
    }

    @Override
    public boolean isApproved(long workspaceId, UUID reviewId) {
        return reviews.isAnsweredBoardReview(workspaceId, reviewId);
    }
}
