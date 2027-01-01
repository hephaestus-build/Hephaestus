package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendAdapter;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The age of the oldest feedback on the work that may be sent and has no posted copy, as the gauge
 * {@code practice.feedback.oldest.waiting}, from one read each 30 seconds, never one read per scrape. It sees the
 * feedback that never arrives, which the first-delivery histogram cannot. Feedback that waits
 * for the developer to open a conversation does not count: it waits for a person, not for the pipeline.
 *
 * <p>No reading, no claim: the gauge is NaN before the first read and after a read that failed.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Delivery gauges summarize the instance without reading feedback content")
class FeedbackDeliveryFreshness {

    private static final Logger log = LoggerFactory.getLogger(FeedbackDeliveryFreshness.class);

    private final FeedbackRepository feedback;
    private final ActionAttempts attempts;
    private final AtomicReference<@Nullable Integer> sendAttempts = new AtomicReference<>();
    private final AtomicReference<@Nullable Double> oldest = new AtomicReference<>();

    FeedbackDeliveryFreshness(FeedbackRepository feedback, ActionAttempts attempts, MeterRegistry registry) {
        this.feedback = feedback;
        this.attempts = attempts;
        Gauge.builder(FeedbackMetrics.FEEDBACK_OLDEST_WAITING, oldest, FeedbackDeliveryFreshness::seconds)
                .description("Seconds since the oldest feedback on the work that may be sent and has no posted copy;"
                        + " 0 when none waits, NaN before the first read and after a failed read")
                .baseUnit("seconds")
                .register(registry);
        Gauge.builder(FeedbackMetrics.FEEDBACK_SEND_ATTEMPTS, sendAttempts, value -> {
                    Integer current = value.get();
                    return current == null ? Double.NaN : current.doubleValue();
                })
                .description("Most attempts of a feedback send that has not ended; NaN without a successful read")
                .register(registry);
        Gauge.builder(FeedbackMetrics.FEEDBACK_SEND_READBACK_LIMIT, () -> FeedbackSendQueue.MAX_ATTEMPTS)
                .description("Attempts at which a feedback send whose copies stay unresolved ends")
                .register(registry);
    }

    @OrganizationJob
    @Scheduled(fixedDelay = 30, initialDelay = 10, timeUnit = TimeUnit.SECONDS)
    void sample() {
        try {
            Double seconds = feedback.oldestWaitingOnWorkSeconds();
            oldest.set(seconds == null ? 0.0 : seconds);
        } catch (RuntimeException e) {
            oldest.set(null);
            log.warn(
                    "Feedback delivery freshness read failed, reporting no value: errorType={}",
                    e.getClass().getName());
        }
        try {
            sendAttempts.set(attempts.maxLive(Set.of(FeedbackSendAdapter.KIND)));
        } catch (RuntimeException e) {
            sendAttempts.set(null);
            log.warn(
                    "Feedback send attempts read failed: errorType={}",
                    e.getClass().getName());
        }
    }

    private static double seconds(AtomicReference<@Nullable Double> oldest) {
        Double value = oldest.get();
        return value == null ? Double.NaN : value;
    }
}
