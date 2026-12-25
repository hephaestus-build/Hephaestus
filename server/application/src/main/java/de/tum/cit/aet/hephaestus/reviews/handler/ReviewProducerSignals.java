package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Counts and logs the producer that a seal chose, once the seal commits: a seal that rolls back chose nothing. It
 * carries scoped ids and closed codes only.
 */
@Component
@ConditionalOnServerRole
public class ReviewProducerSignals {
    private static final Logger log = LoggerFactory.getLogger(ReviewProducerSignals.class);

    private final MeterRegistry meters;

    public ReviewProducerSignals(MeterRegistry meters) {
        this.meters = meters;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void on(ReviewProducerChosen chosen) {
        String producer = chosen.producer().name().toLowerCase(Locale.ROOT);
        String reason = chosen.reason().name().toLowerCase(Locale.ROOT);
        meters.counter(AgentMetrics.AGENT_JOB_FEEDBACK_PRODUCER, "producer", producer, "reason", reason)
                .increment();
        log.atInfo()
                .addKeyValue("event.name", "review.producer.chosen")
                .addKeyValue("workspace.id", chosen.workspaceId())
                .addKeyValue("review.id", chosen.reviewId())
                .addKeyValue("job.id", chosen.jobId())
                .addKeyValue("feedback.producer", producer)
                .addKeyValue(
                        "feedback.producer.reason",
                        shownToStaff(chosen.reason()).name().toLowerCase(Locale.ROOT))
                .log("Review producer chosen");
    }

    /** The record names the review, and a person's AI choice is private: it reads as an owner whom no write admits. */
    private static FeedbackProducerReason shownToStaff(FeedbackProducerReason reason) {
        return reason == FeedbackProducerReason.AUTHOR_NOT_CONSENTING ? FeedbackProducerReason.OWNER_REFUSED : reason;
    }
}
