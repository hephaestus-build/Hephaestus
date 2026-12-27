package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Checks one occasion in its own transaction. A failure is counted and does not stop the pass. */
@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewOccasionAttempts {
    private final ReviewRequestTransactions transactions;
    private final MeterRegistry meters;

    boolean run(long workspaceId, UUID eventId, Runnable operation) {
        try {
            transactions.run(operation);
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
