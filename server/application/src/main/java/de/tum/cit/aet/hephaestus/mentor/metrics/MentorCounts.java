package de.tum.cit.aet.hephaestus.mentor.metrics;

import de.tum.cit.aet.hephaestus.mentor.runtime.ReplyShape;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * The Mentor's counters. It binds every {@link MentorCount}, every {@link CheckRefusal} and every part and rule of a
 * {@link ReplyShape} when it is built, so each series reads 0 from start.
 */
public final class MentorCounts {
    private final Map<MentorCount, Counter> counters = new EnumMap<>(MentorCount.class);
    private final Map<CheckRefusal, Counter> checkRefusals = new EnumMap<>(CheckRefusal.class);
    private final Map<ReplyShape.Part, Map<ReplyShape.Rule, Counter>> replyShapes =
            new EnumMap<>(ReplyShape.Part.class);

    public MentorCounts(MeterRegistry registry) {
        for (var count : MentorCount.values()) {
            var builder = switch (count.meter()) {
                case ANSWER_TEXT_MISSING ->
                    Counter.builder(MentorMetrics.ANSWER_TEXT_MISSING)
                            .description("Answer effects whose committed answer text was missing at the proof");
                case REVIEW_PASS_FAILURES -> Counter.builder(MentorMetrics.REVIEW_PASS_FAILURES);
                case PERSONAL_QUESTION -> Counter.builder(MentorMetrics.PERSONAL_QUESTION);
                case TEAM_POST -> Counter.builder(MentorMetrics.TEAM_POST);
                case TEAM_QUESTION -> Counter.builder(MentorMetrics.TEAM_QUESTION);
                case REVISIT_REFUSED -> Counter.builder(MentorMetrics.REVISIT_REFUSED);
                case TEAM_REPLY_REFUSED -> Counter.builder(MentorMetrics.TEAM_REPLY_REFUSED);
                case TEAM_GUIDANCE_INVALID -> Counter.builder(MentorMetrics.TEAM_GUIDANCE_INVALID);
                case TEAM_CHOICE_DROPPED -> Counter.builder(MentorMetrics.TEAM_CHOICE_DROPPED);
                case TEAM_CHOICE_DECLINED -> Counter.builder(MentorMetrics.TEAM_CHOICE_DECLINED);
                case REVIEW_CALL_REFUSED -> Counter.builder(MentorMetrics.REVIEW_CALL_REFUSED);
                case PROVIDER_UNAVAILABLE ->
                    Counter.builder(MentorMetrics.PROVIDER_UNAVAILABLE)
                            .description("Mentor requests that failed because the AI provider was unavailable");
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
        for (var part : ReplyShape.Part.values()) {
            var rules = new EnumMap<ReplyShape.Rule, Counter>(ReplyShape.Rule.class);
            for (var rule : ReplyShape.Rule.values())
                rules.put(
                        rule,
                        Counter.builder(MentorMetrics.TEAM_REPLY_SHAPE)
                                .description("Shape failures of team mentor replies, by the reply part and the rule")
                                .tag("part", part.label())
                                .tag("rule", rule.name())
                                .register(registry));
            replyShapes.put(part, rules);
        }
    }

    /** Counts a reply, choice, revisit or guidance entry that breaks the tool's shape at the part of its path. */
    public void replyShape(ReplyShape shape) {
        Objects.requireNonNull(
                        Objects.requireNonNull(replyShapes.get(shape.path().part()))
                                .get(shape.rule()))
                .increment();
    }

    /** Counts an answer that the work place refused at {@code refusal}. */
    public void checkRefused(CheckRefusal refusal) {
        Objects.requireNonNull(checkRefusals.get(refusal)).increment();
    }

    public void increment(MentorCount count) {
        Objects.requireNonNull(counters.get(count)).increment();
    }
}
