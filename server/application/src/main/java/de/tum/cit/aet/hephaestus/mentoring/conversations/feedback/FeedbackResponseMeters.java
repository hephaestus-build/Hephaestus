package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
class FeedbackResponseMeters {
    private final Counter addressed;
    private final Counter other;

    // Register both series at zero so increase() sees the first answer after a restart.
    FeedbackResponseMeters(MeterRegistry registry) {
        addressed = registry.counter(FeedbackMetrics.FEEDBACK_RESPONSE, "resolution", "addressed");
        other = registry.counter(FeedbackMetrics.FEEDBACK_RESPONSE, "resolution", "other");
    }

    void responded(FeedbackResolution resolution) {
        switch (resolution) {
            case ADDRESSED -> addressed.increment();
            case DISAGREE, NOT_APPLICABLE -> other.increment();
        }
    }
}
