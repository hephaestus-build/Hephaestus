package de.tum.cit.aet.hephaestus.mentor.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest.EndReason;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest.State;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class MentorCountsTest {

    @Test
    void shouldBindBothAgesAndEveryCounterBeforeTheFirstWrite() {
        var registry = new SimpleMeterRegistry();
        try {
            var counts = new MentorCounts(registry);
            var initial = registry.getMeters();
            assertThat(registry.get(MentorMetrics.REVIEW_WAITING).gauges())
                    .hasSize(2)
                    .allSatisfy(gauge -> assertThat(gauge.value()).isNaN());
            assertThat(registry.get(MentorMetrics.REVIEW_EVENT).counters())
                    .hasSize(Reason.values().length + 1)
                    .allSatisfy(counter -> assertThat(counter.count()).isZero());
            assertThat(registry.get(MentorMetrics.REVIEW_REQUEST_ENDED).counters())
                    .hasSize(EndReason.values().length + ReviewOutcome.values().length + 1)
                    .allSatisfy(counter -> assertThat(counter.count()).isZero());

            counts.eventTaken(null);
            for (var reason : Reason.values()) counts.eventTaken(reason);
            for (var work : ReviewOutcome.values()) counts.requestEnded(State.ANSWERED, EndReason.REVIEWED, work);
            for (var reason : EndReason.values()) counts.requestEnded(State.FAILED, reason, ReviewOutcome.NOT_RUN);
            counts.requestEnded(State.EXPIRED, EndReason.DEADLINE_PASSED, ReviewOutcome.NOT_RUN);
            counts.increment(MentorCount.REVIEW_WAITING_READ_FAILED);
            counts.waiting(MentorCounts.Stage.EVENT, 1.5);
            counts.waiting(MentorCounts.Stage.ATTEMPT, 8.0);

            assertThat(registry.getMeters()).containsExactlyInAnyOrderElementsOf(initial);
            assertThat(registry.get(MentorMetrics.REVIEW_EVENT).counters())
                    .allSatisfy(counter -> assertThat(counter.count()).isOne());
            assertThat(registry.get(MentorMetrics.REVIEW_REQUEST_ENDED).counters())
                    .allSatisfy(counter -> assertThat(counter.count()).isOne());
        } finally {
            registry.close();
        }
    }
}
