package de.tum.cit.aet.hephaestus.plans.definitions;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Whether Hephaestus may write first to a person about a due moment (ADR 0196). It calls no model and reads no stored
 * data. The caller checks the person's access to the workspace first, and asks again directly before the text is shown.
 */
final class SpeakFirst {
    /** Longer than the usual quiet hours. Thus, a moment of the evening is still in time in the morning. */
    static final Duration IN_TIME = Duration.ofHours(12);

    private SpeakFirst() {}

    @Schema(name = "PlanSilence")
    enum Silence {
        /** The person did not say yes to messages about this plan. */
        NO_YES,
        PAUSED,
        MILESTONE_LEFT_OUT,
        MILESTONE_DONE,
        /** The moment is too long ago. It never comes later as a surprise. */
        MISSED,
        /** The person did not open the last message about a plan yet. */
        UNREAD_MESSAGE,
        WROTE_TODAY,
    }

    sealed interface Answer {
        record Speak() implements Answer {}

        /** Ask again at this time. */
        record Wait(Instant until) implements Answer {}

        record Silent(Silence reason) implements Answer {}
    }

    /**
     * @param quietUntil the end of the quiet hours that hold now, or null
     * @param unread whether a message about any plan waits unread
     * @param wroteToday whether Hephaestus wrote first today, about any plan in any workspace
     */
    record Facts(Instant now, boolean paused, @Nullable Instant quietUntil, boolean unread, boolean wroteToday) {}

    static Answer decide(PlanSchedule.DueMoment moment, PersonPlan person, Facts facts) {
        if (!person.saidYes()) return new Answer.Silent(Silence.NO_YES);
        if (facts.paused()) return new Answer.Silent(Silence.PAUSED);
        if (moment.milestone() != null) {
            var milestone = person.milestone(moment.milestone());
            if (milestone.leftOut()) return new Answer.Silent(Silence.MILESTONE_LEFT_OUT);
            if (milestone.doneAt() != null && !milestone.doneAt().isAfter(facts.now())) {
                return new Answer.Silent(Silence.MILESTONE_DONE);
            }
        }
        if (facts.now().isAfter(moment.at().plus(IN_TIME))) return new Answer.Silent(Silence.MISSED);
        if (facts.quietUntil() != null) return new Answer.Wait(facts.quietUntil());
        if (facts.unread()) return new Answer.Silent(Silence.UNREAD_MESSAGE);
        if (facts.wroteToday()) return new Answer.Silent(Silence.WROTE_TODAY);
        return new Answer.Speak();
    }
}
