package de.tum.cit.aet.hephaestus.mentor.metrics;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Disposition;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest.EndReason;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest.State;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** One owner per server. The registry holds weak references to the ages, so the owner keeps them live. */
@Component
@ConditionalOnServerRole
public final class MentorCounts {
    public enum Stage {
        EVENT,
        ATTEMPT
    }

    private static final class Age {
        private volatile double seconds = Double.NaN;

        double seconds() {
            return seconds;
        }
    }

    private final Map<MentorCount, Counter> counters = new EnumMap<>(MentorCount.class);
    private final Map<Stage, Age> waiting = new EnumMap<>(Stage.class);
    private final Counter opened;
    private final Map<Reason, Counter> recorded = new EnumMap<>(Reason.class);
    private final Map<End, Counter> ended = new HashMap<>();

    public MentorCounts(MeterRegistry registry) {
        counters.put(
                MentorCount.REVIEW_WAITING_READ_FAILED,
                Counter.builder(MentorMetrics.REVIEW_WAITING_READ_FAILED)
                        .description("Reads of the age of the oldest waiting mentor review work that failed")
                        .register(registry));
        for (Stage stage : Stage.values()) {
            var age = new Age();
            waiting.put(stage, age);
            Gauge.builder(MentorMetrics.REVIEW_WAITING, age, Age::seconds)
                    .description(
                            "Seconds since the oldest mentor review work of the stage began to wait; 0 when none waits, NaN before the first read")
                    .tag("stage", label(stage))
                    .baseUnit("seconds")
                    .register(registry);
        }
        opened = registry.counter(
                MentorMetrics.REVIEW_EVENT, "disposition", label(Disposition.OPENED), "reason", label(null));
        for (Reason reason : Reason.values()) {
            recorded.put(
                    reason,
                    registry.counter(
                            MentorMetrics.REVIEW_EVENT,
                            "disposition",
                            label(Disposition.RECORDED),
                            "reason",
                            label(reason)));
        }
        for (End end : End.series()) {
            ended.put(
                    end,
                    registry.counter(
                            MentorMetrics.REVIEW_REQUEST_ENDED,
                            "state",
                            label(end.state()),
                            "end_reason",
                            label(end.reason()),
                            "work",
                            label(end.work())));
        }
    }

    public void increment(MentorCount count) {
        Objects.requireNonNull(counters.get(count)).increment();
    }

    public void eventTaken(@Nullable Reason refusal) {
        (refusal == null ? opened : Objects.requireNonNull(recorded.get(refusal))).increment();
    }

    public void requestEnded(State state, @Nullable EndReason reason, ReviewOutcome work) {
        Objects.requireNonNull(ended.get(new End(state, reason, work))).increment();
    }

    public void waiting(Stage stage, double seconds) {
        Objects.requireNonNull(waiting.get(stage)).seconds = Math.max(0.0, seconds);
    }

    private static String label(@Nullable Enum<?> code) {
        return code == null ? "none" : code.name().toLowerCase(Locale.ROOT);
    }

    /** Only an answered review has a decision. Avoid binding every outcome for every failure. */
    private record End(State state, @Nullable EndReason reason, ReviewOutcome work) {
        static List<End> series() {
            var series = new ArrayList<End>();
            for (var work : ReviewOutcome.values()) {
                series.add(new End(State.ANSWERED, EndReason.REVIEWED, work));
            }
            for (var reason : EndReason.values()) {
                series.add(new End(State.FAILED, reason, ReviewOutcome.NOT_RUN));
            }
            series.add(new End(State.EXPIRED, EndReason.DEADLINE_PASSED, ReviewOutcome.NOT_RUN));
            return series;
        }
    }
}
