package de.tum.cit.aet.hephaestus.reviews.checks.metrics;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Whether people trust the checks: what reviews conclude and what people mark. A practice is
 * no label, because each workspace can add practices. Call these after the commit.
 */
@Component
public class PracticeTrustMeters {

    private final MeterRegistry registry;

    /** Registers every series at zero, so that {@code increase()} also sees the first event after a start. */
    public PracticeTrustMeters(MeterRegistry registry) {
        this.registry = registry;
        for (CheckOutcome outcome : CheckOutcome.values()) recordedCounter(outcome);
        for (CheckMarkKind kind : CheckMarkKind.values()) {
            markedCounter(kind, false);
            markedCounter(kind, true);
        }
    }

    public void recorded(CheckOutcome outcome) {
        recordedCounter(outcome).increment();
    }

    public void marked(CheckMarkKind kind, boolean removed) {
        markedCounter(kind, removed).increment();
    }

    private Counter recordedCounter(CheckOutcome outcome) {
        return registry.counter(PracticeMetrics.CHECK_RECORDED, "outcome", label(outcome));
    }

    private Counter markedCounter(CheckMarkKind kind, boolean removed) {
        return registry.counter(
                PracticeMetrics.CHECK_MARKED, "kind", label(kind), "change", removed ? "removed" : "set");
    }

    private static String label(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
