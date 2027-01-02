package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

/** The one check of a program. It calls no model and reads no stored data. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ProgramValidation {
    private static final int LONGEST_PROGRAM_IN_YEARS = 2;
    private static final int FIRST_YEAR = 2000;
    private static final int LAST_YEAR = 2100;

    private final Validator validator;

    /** @param field the place in the document, such as {@code steps[1].dueOn} */
    @Schema(name = "ProgramProblem")
    record Problem(@NonNull String field, @NonNull String message) {}

    /**
     * Everything that must change before the program can be used, or nothing.
     *
     * @param published the name of each step that any version published, by its key. People said that they are done with
     *     what the name asked, so another requirement needs another key
     */
    List<Problem> problems(ProgramDocument program, Map<String, String> published) {
        var problems = validator.validate(program).stream()
                .map(violation -> new Problem(violation.getPropertyPath().toString(), violation.getMessage()))
                .sorted(Comparator.comparing(Problem::field).thenComparing(Problem::message))
                .collect(Collectors.toCollection(ArrayList::new));
        // A draft can miss each field. A rule that compares fields reads only those without a problem of their own.
        var wrong = problems.stream().map(Problem::field).collect(Collectors.toSet());
        boolean startsInRange = program.startsOn() != null
                && program.startsOn().getYear() >= FIRST_YEAR
                && program.startsOn().getYear() <= LAST_YEAR;
        if (program.startsOn() != null && !startsInRange) {
            problems.add(new Problem("startsOn", "Choose a start between the years 2000 and 2100."));
        }
        // The dates are counted from the start. Near the last date that Java knows, that would fail.
        boolean dated = startsInRange && program.endsOn() != null;
        if (dated && program.endsOn().isBefore(program.startsOn())) {
            problems.add(new Problem("endsOn", "The program must not end before it starts."));
        } else if (dated && program.endsOn().isAfter(program.startsOn().plusYears(LONGEST_PROGRAM_IN_YEARS))) {
            problems.add(new Problem("endsOn", "A program can last at most two years."));
        }
        var steps = new HashSet<String>();
        boolean everyStepHasItsKey = program.steps() != null;
        for (int i = 0; program.steps() != null && i < program.steps().size(); i++) {
            var step = program.steps().get(i);
            String field = "steps[" + i + "]";
            if (step == null || wrong.contains(field + ".key")) {
                everyStepHasItsKey = false;
            } else if (!steps.add(step.key())) {
                problems.add(new Problem(field + ".key", "Another step has this key."));
            }
            if (step != null) checkStep(program, step, field, dated, wrong, published, problems);
        }
        var moments = new HashSet<String>();
        for (int i = 0; program.moments() != null && i < program.moments().size(); i++) {
            var moment = program.moments().get(i);
            String field = "moments[" + i + "]";
            if (moment == null) continue;
            if (!wrong.contains(field + ".key") && !moments.add(moment.key())) {
                problems.add(new Problem(field + ".key", "Another moment has this key."));
            }
            if (moment instanceof ProgramDocument.AroundStep around
                    && around.step() != null
                    && everyStepHasItsKey
                    && !steps.contains(around.step())) {
                problems.add(new Problem(
                        field + ".step",
                        "No step has this key. Choose one of: "
                                + steps.stream().sorted().collect(Collectors.joining(", ")) + "."));
            }
        }
        return List.copyOf(problems);
    }

    private static void checkStep(
            ProgramDocument program,
            ProgramDocument.Step step,
            String field,
            boolean dated,
            Set<String> wrong,
            Map<String, String> published,
            List<Problem> problems) {
        String publishedName = step.key() == null ? null : published.get(step.key());
        if (publishedName != null && !wrong.contains(field + ".name") && !publishedName.equals(step.name())) {
            problems.add(new Problem(
                    field + ".name",
                    "People already have this step as “" + publishedName
                            + "”. Keep this name, or add a new step for something else."));
        }
        if (step.dueOn() == null && step.dueAfterDays() == null) {
            problems.add(new Problem(field, "Give the step a due date or a number of days."));
        } else if (step.dueOn() != null && step.dueAfterDays() != null) {
            problems.add(new Problem(field, "Give the step a due date or a number of days, not both."));
        } else if (dated
                && step.dueOn() != null
                && (step.dueOn().isBefore(program.startsOn()) || step.dueOn().isAfter(program.endsOn()))) {
            problems.add(new Problem(
                    field + ".dueOn", "The due date must be between the start and the end of the program."));
        } else if (dated
                && step.dueAfterDays() != null
                && !wrong.contains(field + ".dueAfterDays")
                && program.startsOn()
                        .plusDays(step.dueAfterDays().longValueExact())
                        .isAfter(program.endsOn())) {
            problems.add(new Problem(field + ".dueAfterDays", "The program ends before this step is due."));
        }
    }
}
