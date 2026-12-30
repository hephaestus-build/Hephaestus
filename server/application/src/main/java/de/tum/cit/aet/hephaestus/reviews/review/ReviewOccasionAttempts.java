package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Counts failures that prevent a claim or a retry. A failure is counted and does not stop the pass. */
@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewOccasionAttempts {
    private final MeterRegistry meters;

    void failed(RuntimeException failure) {
        meters.counter(PracticeMetrics.REVIEW_OCCASION_FAILURES).increment();
        log.warn(
                "Could not check pending review occasions, failure={}",
                failure.getClass().getSimpleName());
    }

    boolean run(long workspaceId, UUID eventId, Runnable operation) {
        try {
            operation.run();
            return true;
        } catch (RuntimeException failure) {
            meters.counter(PracticeMetrics.REVIEW_OCCASION_FAILURES).increment();
            log.warn(
                    "Could not check a review occasion, workspaceId={}, eventId={}, failure={}",
                    workspaceId,
                    eventId,
                    failure.getClass().getSimpleName());
            return false;
        }
    }
}
