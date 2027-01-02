package de.tum.cit.aet.hephaestus.reviews.evidence.context;

import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceCopies;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Removes the evidence copies that a capture on this server could not close. A pass runs every {@link #INTERVAL}. An
 * incomplete pass does not advance the last-success signal.
 */
@Component
@ConditionalOnServerRole
public class EvidenceReconciler {
    private static final Logger log = LoggerFactory.getLogger(EvidenceReconciler.class);

    public static final Duration INTERVAL = Duration.ofSeconds(30);

    private final ReentrantLock passes = new ReentrantLock();

    private final EvidenceCopies copies;
    private final Clock clock;
    private final AtomicLong lastSuccess = new AtomicLong();
    private final Counter failures;

    public EvidenceReconciler(EvidenceCopies copies, Clock clock, MeterRegistry meters) {
        this.copies = copies;
        this.clock = clock;
        Gauge.builder(AgentMetrics.EVIDENCE_RECONCILE_LAST_SUCCESS, lastSuccess, AtomicLong::get)
                .description("When this server last removed every evidence copy without an owner")
                .baseUnit("seconds")
                .register(meters);
        failures = Counter.builder(AgentMetrics.EVIDENCE_RECONCILE_FAILURES)
                .description("Evidence copies that a reconcile pass could not remove, and passes that failed")
                .register(meters);
    }

    /** One pass. A pass succeeds only when no copy remains; each one that remains counts as a failure. */
    public void reconcile() {
        passes.lock();
        try {
            int remaining = remaining();
            if (remaining > 0) {
                failures.increment(remaining);
                log.warn("Evidence reconcile left copies for the next pass: count={}", remaining);
                return;
            }
            lastSuccess.set(clock.instant().getEpochSecond());
        } finally {
            passes.unlock();
        }
    }

    private int remaining() {
        try {
            return copies.removeAbandoned();
        } catch (RuntimeException failure) {
            log.warn("Evidence reconcile failed: error={}", failure.getClass().getSimpleName(), failure);
            return 1;
        }
    }
}
