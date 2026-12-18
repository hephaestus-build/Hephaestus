package de.tum.cit.aet.hephaestus.mentor.metrics;

import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * The Mentor's counters. It binds every {@link MentorCount} and every {@link CheckRefusal} when it is built, so each
 * series reads 0 from start.
 */
public final class MentorCounts {
    private final Map<MentorCount, Counter> counters = new EnumMap<>(MentorCount.class);
    private final Map<CheckRefusal, Counter> checkRefusals = new EnumMap<>(CheckRefusal.class);

    public MentorCounts(MeterRegistry registry) {
        for (var count : MentorCount.values()) {
            var builder = switch (count.meter()) {
                case ANSWER_TEXT_MISSING ->
                    Counter.builder(MentorMetrics.ANSWER_TEXT_MISSING)
                            .description("Answer effects whose committed answer text was missing at the proof");
                case REVIEW_PASS_FAILURES -> Counter.builder(MentorMetrics.REVIEW_PASS_FAILURES);
                case TEAM_POST -> Counter.builder(MentorMetrics.TEAM_POST);
                case TEAM_QUESTION -> Counter.builder(MentorMetrics.TEAM_QUESTION);
                case REVISIT_REFUSED -> Counter.builder(MentorMetrics.REVISIT_REFUSED);
                case TEAM_REPLY_REFUSED -> Counter.builder(MentorMetrics.TEAM_REPLY_REFUSED);
                case TEAM_GUIDANCE_INVALID -> Counter.builder(MentorMetrics.TEAM_GUIDANCE_INVALID);
                case REVIEW_CALL_REFUSED -> Counter.builder(MentorMetrics.REVIEW_CALL_REFUSED);
            };
            String label = count.label();
            String value = count.value();
            if (label != null && value != null) builder = builder.tag(label, value);
            counters.put(count, builder.register(registry));
        }
        for (var refusal : CheckRefusal.values())
            checkRefusals.put(
                    refusal,
                    Counter.builder(MentorMetrics.CHECK_REFUSED)
                            .description("Mentor answers that the work place refused, by the step that refused them")
                            .tag("refusal", refusal.name())
                            .register(registry));
    }

    /** Counts an answer that the work place refused at {@code refusal}. */
    public void checkRefused(CheckRefusal refusal) {
        Objects.requireNonNull(checkRefusals.get(refusal)).increment();
    }

    public void increment(MentorCount count) {
        Objects.requireNonNull(counters.get(count)).increment();
    }
}
