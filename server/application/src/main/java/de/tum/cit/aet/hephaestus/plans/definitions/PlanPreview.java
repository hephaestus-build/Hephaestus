package de.tum.cit.aet.hephaestus.plans.definitions;

import de.tum.cit.aet.hephaestus.plans.definitions.PersonPlan.OwnMilestone;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * What a plan would do for four invented people, from its first day to its last. It asks {@link SpeakFirst}, as a real
 * moment does. It calls no model and reads no person.
 */
final class PlanPreview {
    private static final int LATER = 3;

    private PlanPreview() {}

    /** Each of them opens every message. All but the last said yes. */
    @Schema(name = "PlanInventedPerson")
    enum InventedPerson {
        /** Reaches each milestone on its day. */
        ON_TIME,
        /** Had the first milestone done when the plan started. */
        DONE_EARLY,
        /** Moved the first milestone three days later, and did not mark it as done. */
        NEEDS_MORE_TIME,
        ONLY_WHEN_ASKED,
    }

    /** @param silence why Hephaestus stays silent, or null when it writes */
    @Schema(name = "PlanPreviewStep")
    record Step(
            @NonNull Instant at,

            @NonNull @Schema(description = "The key of the moment")
            String moment,

            @Schema(description = "The key of the milestone that the moment belongs to") @Nullable
            String milestone,

            @Schema(description = "Why Hephaestus stays silent. Absent when it writes")
            SpeakFirst.@Nullable Silence silence) {}

    @Schema(name = "PlanPreviewTimeline")
    record Timeline(@NonNull InventedPerson person, @NonNull List<Step> steps) {}

    /** @param plan a plan without problems ({@link PlanCheck}) */
    static List<Timeline> of(PlanDocument plan) {
        return Arrays.stream(InventedPerson.values())
                .map(person -> new Timeline(person, steps(plan, invent(plan, person))))
                .toList();
    }

    private static List<Step> steps(PlanDocument plan, PersonPlan person) {
        var quietHours = QuietHours.usual(plan.timeZone());
        var steps = new ArrayList<Step>();
        LocalDate lastWrote = null;
        for (var moment : PlanSchedule.moments(plan, person)) {
            Instant now = moment.at();
            var answer = SpeakFirst.decide(moment, person, facts(plan, now, quietHours, lastWrote));
            if (answer instanceof SpeakFirst.Answer.Wait(Instant until)) {
                now = until;
                answer = SpeakFirst.decide(moment, person, facts(plan, now, quietHours, lastWrote));
            }
            switch (answer) {
                case SpeakFirst.Answer.Speak() -> {
                    lastWrote = now.atZone(plan.timeZone()).toLocalDate();
                    steps.add(new Step(now, moment.moment(), moment.milestone(), null));
                }
                case SpeakFirst.Answer.Silent(var reason) ->
                    steps.add(new Step(now, moment.moment(), moment.milestone(), reason));
                case SpeakFirst.Answer.Wait(var until) ->
                    throw new IllegalStateException("The quiet hours do not end at " + until);
            }
        }
        // A moment that waited for the morning comes after what stayed silent in the night.
        steps.sort(Comparator.comparing(Step::at));
        return List.copyOf(steps);
    }

    private static SpeakFirst.Facts facts(
            PlanDocument plan, Instant now, QuietHours quietHours, @Nullable LocalDate lastWrote) {
        var today = now.atZone(plan.timeZone()).toLocalDate();
        return new SpeakFirst.Facts(now, false, quietHours.endAfter(now), false, today.equals(lastWrote));
    }

    private static PersonPlan invent(PlanDocument plan, InventedPerson invented) {
        var unchanged = new PersonPlan(plan.startsOn(), true, Map.of());
        String first = plan.milestones().stream()
                .map(PlanDocument.Milestone::key)
                .min(Comparator.comparing(key -> PlanSchedule.dateOf(plan, unchanged, key)))
                .orElseThrow();
        var milestones = new HashMap<String, OwnMilestone>();
        for (var milestone : plan.milestones()) {
            boolean isFirst = milestone.key().equals(first);
            if (isFirst && invented == InventedPerson.NEEDS_MORE_TIME) {
                milestones.put(milestone.key(), new OwnMilestone(LATER, false, null));
                continue;
            }
            LocalDate doneOn = isFirst && invented == InventedPerson.DONE_EARLY
                    ? plan.startsOn()
                    : PlanSchedule.dateOf(plan, unchanged, milestone.key()).plusDays(1);
            milestones.put(
                    milestone.key(),
                    new OwnMilestone(
                            0, false, doneOn.atStartOfDay(plan.timeZone()).toInstant()));
        }
        return new PersonPlan(plan.startsOn(), invented != InventedPerson.ONLY_WHEN_ASKED, milestones);
    }
}
