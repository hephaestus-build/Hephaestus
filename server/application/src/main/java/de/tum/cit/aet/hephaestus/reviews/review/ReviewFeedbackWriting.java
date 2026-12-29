package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/** Records the feedback outcome while the caller holds the review. */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "review", propagate = false)
public class ReviewFeedbackWriting {
    private final Counter failed;

    public ReviewFeedbackWriting(MeterRegistry meters) {
        this.failed = meters.counter(PracticeMetrics.REVIEW_FEEDBACK_FAILED);
    }

    public void record(Review review, FeedbackWriting outcome) {
        if (review.getFeedbackWriting() != null) return;
        review.setFeedbackWriting(outcome);
        if (outcome == FeedbackWriting.FAILED) TransactionCallbacks.afterCommit(failed::increment);
    }
}
