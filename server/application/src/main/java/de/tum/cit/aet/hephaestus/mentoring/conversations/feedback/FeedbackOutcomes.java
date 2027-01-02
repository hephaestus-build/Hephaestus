package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackDestination;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** Counts a review that ended with a practice not met and without a text for its person. */
@Component
@ConditionalOnServerRole
public class FeedbackOutcomes {

    private final MeterRegistry registry;

    /**
     * Registers each destination at zero. A series that first appears with a count has no earlier sample, so {@code
     * increase()} would miss it after each start.
     */
    public FeedbackOutcomes(MeterRegistry registry) {
        this.registry = registry;
        for (FeedbackDestination destination : FeedbackDestination.values()) {
            notWrittenTo(destination);
        }
    }

    /**
     * Counts once the transaction commits. It writes no log line: a failed text for one person says that there was
     * something private to say.
     */
    void notWritten(FeedbackDestination destination) {
        afterCommit(notWrittenTo(destination)::increment);
    }

    private Counter notWrittenTo(FeedbackDestination destination) {
        return registry.counter(
                FeedbackMetrics.FEEDBACK_SETTLED,
                "destination",
                label(destination.name()),
                "state",
                "withheld",
                "reason",
                label(SilenceReason.NOT_WRITTEN.name()));
    }

    private static String label(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
