package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/** Records the feedback outcome while the caller holds the review. */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "review", propagate = false)
public class ReviewFeedbackWriting {
    private final Counter failed;
    private final Clock clock;

    public ReviewFeedbackWriting(MeterRegistry meters, Clock clock) {
        this.failed = meters.counter(PracticeMetrics.REVIEW_FEEDBACK_FAILED);
        this.clock = clock;
    }

    public void record(Review review, FeedbackWriting outcome, boolean workAnswered) {
        if (review.getFeedbackWriting() != null) return;
        if (workAnswered && review.getWorkFeedbackAt() == null) review.setWorkFeedbackAt(clock.instant());
        review.setFeedbackWriting(outcome);
        if (outcome == FeedbackWriting.FAILED) TransactionCallbacks.afterCommit(failed::increment);
    }
}
