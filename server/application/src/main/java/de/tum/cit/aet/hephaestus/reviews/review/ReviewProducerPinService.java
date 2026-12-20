package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWithheldReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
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
    private final ReviewPracticeRepository practices;

    @Override
    public Optional<FeedbackProducer> pinned(long workspaceId, UUID reviewId) {
        return reviews.findFeedbackProducer(workspaceId, reviewId).map(FeedbackProducer::valueOf);
    }

    @Override
    public void pin(long workspaceId, UUID reviewId, FeedbackProducer producer) {
        if (reviews.pinFeedbackProducer(workspaceId, reviewId, producer.name()) != 1)
            throw new IllegalStateException("The review already has its producer");
    }

    @Override
    public void withholdAboutAnotherRole(long workspaceId, UUID reviewId, Collection<Long> practiceIds) {
        var distinct = Set.copyOf(practiceIds);
        if (distinct.isEmpty()) return;
        // Only the first seal withholds, so each practice has a row without a reason. A missing row would leave its
        // feedback open: the seal fails and admits nothing.
        if (practices.withholdFeedback(
                        workspaceId, reviewId, distinct, FeedbackWithheldReason.ABOUT_ANOTHER_ROLE.name())
                != distinct.size()) throw new IllegalStateException("A practice to withhold has no open review row");
    }
}
