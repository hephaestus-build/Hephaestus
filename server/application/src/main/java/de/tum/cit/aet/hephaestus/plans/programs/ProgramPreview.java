package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.plans.programs.PersonProgram.OwnStep;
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
 * What a program would do for four invented people, from its first day to its last. It asks {@link SpeakFirst}, as a real
 * moment does. It calls no model and reads no person.
 */
final class ProgramPreview {
    private static final int LATER = 3;

    private ProgramPreview() {}

    /** Each of them opens every message. All but the last said yes. */
    @Schema(name = "ProgramInventedPerson")
    enum InventedPerson {
        /** Reaches each step on its day. */
        ON_TIME,
        /** Had the first step done when the program started. */
        DONE_EARLY,
        /** Moved the first step three days later, and did not mark it as done. */
        NEEDS_MORE_TIME,
        ONLY_WHEN_ASKED,
    }

    /** @param silence why Hephaestus stays silent, or null when it writes */
    @Schema(name = "ProgramPreviewMoment")
    record PreviewMoment(
            @NonNull Instant at,

            @NonNull @Schema(description = "The key of the moment")
            String moment,

            @Schema(description = "The key of the step that the moment belongs to") @Nullable
            String step,

            @Schema(description = "Why Hephaestus stays silent. Absent when it writes")
            SpeakFirst.@Nullable Silence silence) {}

    @Schema(name = "ProgramPreviewTimeline")
    record Timeline(@NonNull InventedPerson person, @NonNull List<PreviewMoment> moments) {}

    /** @param program a program without problems ({@link ProgramValidation}) */
    static List<Timeline> of(ProgramDocument program) {
        return Arrays.stream(InventedPerson.values())
                .map(person -> new Timeline(person, moments(program, invent(program, person))))
                .toList();
    }

    private static List<PreviewMoment> moments(ProgramDocument program, PersonProgram person) {
        var quietHours = QuietHours.usual(program.timeZone());
        var moments = new ArrayList<PreviewMoment>();
        LocalDate lastWrote = null;
        for (var moment : ProgramSchedule.moments(program, person)) {
            Instant now = moment.at();
            var answer = SpeakFirst.decide(moment, person, facts(program, now, quietHours, lastWrote));
            if (answer instanceof SpeakFirst.Answer.Wait(Instant until)) {
                now = until;
                answer = SpeakFirst.decide(moment, person, facts(program, now, quietHours, lastWrote));
            }
            switch (answer) {
                case SpeakFirst.Answer.Speak() -> {
                    lastWrote = now.atZone(program.timeZone()).toLocalDate();
                    moments.add(new PreviewMoment(now, moment.moment(), moment.step(), null));
                }
                case SpeakFirst.Answer.Silent(var reason) ->
                    moments.add(new PreviewMoment(now, moment.moment(), moment.step(), reason));
                case SpeakFirst.Answer.Wait(var until) ->
                    throw new IllegalStateException("The quiet hours do not end at " + until);
            }
        }
        // A moment that waited for the morning comes after what stayed silent in the night.
        moments.sort(Comparator.comparing(PreviewMoment::at));
        return List.copyOf(moments);
    }

    private static SpeakFirst.Facts facts(
            ProgramDocument program, Instant now, QuietHours quietHours, @Nullable LocalDate lastWrote) {
        var today = now.atZone(program.timeZone()).toLocalDate();
        return new SpeakFirst.Facts(now, false, quietHours.endAfter(now), false, today.equals(lastWrote));
    }

    private static PersonProgram invent(ProgramDocument program, InventedPerson invented) {
        var unchanged = new PersonProgram(program.startsOn(), null, true, Map.of());
        String first = program.steps().stream()
                .map(ProgramDocument.Step::key)
                .min(Comparator.comparing(key -> ProgramSchedule.dueOn(program, unchanged, key)))
                .orElseThrow();
        var steps = new HashMap<String, OwnStep>();
        for (var step : program.steps()) {
            boolean isFirst = step.key().equals(first);
            if (isFirst && invented == InventedPerson.NEEDS_MORE_TIME) {
                steps.put(step.key(), new OwnStep(LATER, false, null));
                continue;
            }
            LocalDate doneOn = isFirst && invented == InventedPerson.DONE_EARLY
                    ? program.startsOn()
                    : ProgramSchedule.dueOn(program, unchanged, step.key()).plusDays(1);
            steps.put(
                    step.key(),
                    new OwnStep(
                            0, false, doneOn.atStartOfDay(program.timeZone()).toInstant()));
        }
        return new PersonProgram(program.startsOn(), null, invented != InventedPerson.ONLY_WHEN_ASKED, steps);
    }
}
