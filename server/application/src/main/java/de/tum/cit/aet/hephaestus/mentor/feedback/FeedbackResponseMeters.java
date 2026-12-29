package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
class FeedbackResponseMeters {
    static final String FEEDBACK_RESPONSE = "practice.feedback.response";
    private final Counter addressed;
    private final Counter other;

    // Register both series at zero so increase() sees the first answer after a restart.
    FeedbackResponseMeters(MeterRegistry registry) {
        addressed = registry.counter(FEEDBACK_RESPONSE, "resolution", "addressed");
        other = registry.counter(FEEDBACK_RESPONSE, "resolution", "other");
    }

    void responded(FeedbackResolution resolution) {
        switch (resolution) {
            case ADDRESSED -> addressed.increment();
            case DISAGREE, NOT_APPLICABLE -> other.increment();
        }
    }
}
