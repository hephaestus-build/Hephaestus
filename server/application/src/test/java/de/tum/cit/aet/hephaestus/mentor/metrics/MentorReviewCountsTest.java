package de.tum.cit.aet.hephaestus.mentor.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class MentorReviewCountsTest {

    @Test
    void shouldBindTheEventCountersBeforeTheFirstWrite() {
        var registry = new SimpleMeterRegistry();
        try {
            var counts = new MentorReviewCounts(registry);
            var initial = registry.getMeters();
            assertThat(registry.get(MentorMetrics.REVIEW_EVENT).counters())
                    .hasSize(Reason.values().length + 1)
                    .allSatisfy(counter -> assertThat(counter.count()).isZero());
            counts.eventTaken(null);
            for (var reason : Reason.values()) counts.eventTaken(reason);
            assertThat(registry.getMeters()).containsExactlyInAnyOrderElementsOf(initial);
            assertThat(registry.get(MentorMetrics.REVIEW_EVENT).counters())
                    .allSatisfy(counter -> assertThat(counter.count()).isOne());
        } finally {
            registry.close();
        }
    }
}
