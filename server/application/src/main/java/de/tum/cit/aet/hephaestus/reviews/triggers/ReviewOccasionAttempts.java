package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Counts failures that prevent a claim or a retry. A failure is counted and does not stop the pass. */
@Slf4j
@Component
@ConditionalOnServerRole
public class ReviewOccasionAttempts {
    private final Counter failures;

    /** Registers the counter at start, so that the alert on its increase also sees the first failure. */
    ReviewOccasionAttempts(MeterRegistry meters) {
        failures = Counter.builder(PracticeMetrics.REVIEW_OCCASION_FAILURES)
                .description("Times the server could not check pending review occasions")
                .register(meters);
    }

    void failed(RuntimeException failure) {
        failures.increment();
        log.warn(
                "Could not check pending review occasions, failure={}",
                failure.getClass().getSimpleName());
    }

    boolean run(long workspaceId, UUID eventId, Runnable operation) {
        try {
            operation.run();
            return true;
        } catch (RuntimeException failure) {
            failed(workspaceId, eventId, failure);
            return false;
        }
    }

    void failed(long workspaceId, UUID eventId, RuntimeException failure) {
        failures.increment();
        log.warn(
                "Could not check a review occasion, workspaceId={}, eventId={}, failure={}",
                workspaceId,
                eventId,
                failure.getClass().getSimpleName());
    }
}
