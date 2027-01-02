package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import io.micrometer.core.instrument.Tags;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** How long the oldest question on the work waits. A server without the runtime answers none, so none is late there. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class QuestionAge {
    private final SessionDeliveries deliveries;
    private final EmergencyStop stop;
    private final StoredGauges gauges;
    private final Clock clock;

    @PostConstruct
    void register() {
        gauges.oldest(FeedbackMetrics.QUESTION_OLDEST_OPEN, this::oldestSeconds)
                .gauge(
                        FeedbackMetrics.QUESTION_OLDEST_OPEN,
                        "Seconds that the oldest question on the work waits for its end, or zero",
                        Tags.empty(),
                        Long::doubleValue);
    }

    private long oldestSeconds() {
        if (stop.isOn()) return 0L;
        return deliveries
                .oldestQuestion()
                .map(asked -> QuestionMeters.between(asked, clock.instant()).toSeconds())
                .orElse(0L);
    }
}
