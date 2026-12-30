package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.IntSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Removes the evidence copies that a capture on this server could not close, and the recorded files of reviews that an
 * earlier release captured and that no job can use. A pass runs every {@link #INTERVAL}. No failed step prevents the
 * other cleanup, and no incomplete pass advances the last-success signal.
 */
@Component
@ConditionalOnServerRole
public class EvidenceReconciler {
    private static final Logger log = LoggerFactory.getLogger(EvidenceReconciler.class);

    public static final Duration INTERVAL = Duration.ofSeconds(30);

    private final ReentrantLock passes = new ReentrantLock();

    private final FabricLayout layout;
    private final AttemptInputs inputs;
    private final Clock clock;
    private final AtomicLong lastSuccess = new AtomicLong();
    private final Counter failures;

    public EvidenceReconciler(FabricLayout layout, AttemptInputs inputs, Clock clock, MeterRegistry meters) {
        this.layout = layout;
        this.inputs = inputs;
        this.clock = clock;
        Gauge.builder(AgentMetrics.EVIDENCE_RECONCILE_LAST_SUCCESS, lastSuccess, AtomicLong::get)
                .description("When this server last removed every evidence copy without an owner")
                .baseUnit("seconds")
                .register(meters);
        failures = Counter.builder(AgentMetrics.EVIDENCE_RECONCILE_FAILURES)
                .description("Evidence copies that a reconcile pass could not remove, and cleanup steps that failed")
                .register(meters);
    }

    /** One pass. A pass succeeds only when no copy remains; each one that remains counts as a failure. */
    public void reconcile() {
        passes.lock();
        try {
            int remaining = step(layout.spool()::reconcile)
                    + step(() -> {
                        inputs.removeEnded();
                        return 0;
                    });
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

    private static int step(IntSupplier cleanup) {
        try {
            return cleanup.getAsInt();
        } catch (RuntimeException failure) {
            log.warn("Evidence reconcile failed: error={}", failure.getClass().getSimpleName(), failure);
            return 1;
        }
    }
}
