package de.tum.cit.aet.hephaestus.mentoring.feedback.thread;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.mentoring.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** How Hephaestus's own thread changes end, by outcome. */
@Component
@ConditionalOnServerRole
public class FeedbackThreadMeters {
    private final MeterRegistry registry;

    /** Registers every series at zero, so {@code increase()} sees the first change of each outcome after a start. */
    public FeedbackThreadMeters(MeterRegistry registry) {
        this.registry = registry;
        counter(null);
        for (FeedbackThreadStopReason reason : FeedbackThreadStopReason.values()) counter(reason);
        for (IntegrationKind provider : new IntegrationKind[] {IntegrationKind.GITHUB, IntegrationKind.GITLAB})
            registry.counter(
                    FeedbackMetrics.FEEDBACK_THREAD_ACTOR_MISMATCH,
                    "provider",
                    provider.name().toLowerCase(Locale.ROOT));
    }

    /** A thread event that resembled Hephaestus's own write but named another account or none. */
    void actorMismatch(@Nullable IntegrationKind provider) {
        registry.counter(
                        FeedbackMetrics.FEEDBACK_THREAD_ACTOR_MISMATCH,
                        "provider",
                        provider == null ? "unknown" : provider.name().toLowerCase(Locale.ROOT))
                .increment();
    }

    /** One change that ended: confirmed when {@code stopped} is null. */
    void record(@Nullable FeedbackThreadStopReason stopped) {
        counter(stopped).increment();
    }

    private Counter counter(@Nullable FeedbackThreadStopReason stopped) {
        return registry.counter(
                FeedbackMetrics.FEEDBACK_THREAD_CHANGES,
                "direction",
                "resolve",
                "outcome",
                stopped == null ? "done" : stopped.name().toLowerCase(Locale.ROOT));
    }
}
