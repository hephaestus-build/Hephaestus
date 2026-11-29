package de.tum.cit.aet.hephaestus.agent.handler;

import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSeals;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewProducerPin;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads the pin that {@link FeedbackProducerSelection} chose and the admission of the job that sealed with it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorReviewSeals implements ReviewSeals {
    private final ReviewProducerPin pins;
    private final ReviewJobRepository jobs;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean sealedFor(SealedReviewRef review, FeedbackProducer producer) {
        if (pins.pinned(review.workspaceId(), review.reviewId())
                .filter(producer::equals)
                .isEmpty()) return false;
        return jobs.findByIdAndWorkspaceId(review.jobId(), review.workspaceId())
                .filter(job -> review.reviewId().equals(job.getReviewId())
                        && review.admissionDigest().equals(job.getAdmissionDigest()))
                .isPresent();
    }
}
