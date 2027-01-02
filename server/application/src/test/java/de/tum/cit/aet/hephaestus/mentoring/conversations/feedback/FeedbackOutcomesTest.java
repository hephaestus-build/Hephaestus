package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackDestination;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class FeedbackOutcomesTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final FeedbackOutcomes outcomes = new FeedbackOutcomes(registry);

    /** A failed text for one person says that there was something private to say, so only a number remains of it. */
    @Test
    void shouldCountFeedbackThatCouldNotBeWrittenAndLogNothing() {
        assertThat(registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                        .tags("state", "withheld", "reason", "not_written")
                        .counters())
                .as("each destination starts at zero, so an alert sees the first failure")
                .hasSize(FeedbackDestination.values().length)
                .allSatisfy(counter -> assertThat(counter.count()).isZero());

        try (var logs = new LogCapture(FeedbackOutcomes.class)) {
            outcomes.notWritten(FeedbackDestination.ON_WORK);
            assertThat(logs.events("feedback.copy.settled")).isEmpty();
        }
        assertThat(registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                        .tags("destination", "on_work", "state", "withheld", "reason", "not_written")
                        .counter()
                        .count())
                .isEqualTo(1);
    }
}
