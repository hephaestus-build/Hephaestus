package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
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
class ReviewProducerPinService implements ReviewProducerPin {
    private final ReviewRepository reviews;
    private final ProductItemQuery items;

    @Override
    public Optional<BoardReview> holdBoardReview(long workspaceId, UUID reviewId) {
        return reviews.lockByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(review -> boardPinned(workspaceId, reviewId))
                .map(review -> new BoardReview(
                        review.getRequestedById(),
                        items.find(workspaceId, review.getItemId())
                                .map(ItemRef::sourceId)
                                .orElse(null)));
    }

    @Override
    public boolean boardPinned(long workspaceId, UUID reviewId) {
        return reviews.findFeedbackProducer(workspaceId, reviewId)
                .filter("BOARD"::equals)
                .isPresent();
    }
}
