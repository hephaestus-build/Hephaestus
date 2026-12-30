package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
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

    @Override
    public boolean boardPinned(long workspaceId, UUID reviewId) {
        return reviews.findFeedbackProducer(workspaceId, reviewId)
                .filter("BOARD"::equals)
                .isPresent();
    }
}
