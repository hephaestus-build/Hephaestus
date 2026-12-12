package de.tum.cit.aet.hephaestus.mentor.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * One counter of the Mentor with fixed labels. Its owner binds it when it is built, so the counter reads 0 before the
 * first increment and an alert over it has a series from start.
 */
public final class MentorCounter {
    private final Counter counter;

    private MentorCounter(Counter counter) {
        this.counter = counter;
    }

    public static MentorCounter of(MeterRegistry registry, String name, String... labels) {
        return new MentorCounter(registry.counter(name, labels));
    }

    public void increment() {
        counter.increment();
    }
}
