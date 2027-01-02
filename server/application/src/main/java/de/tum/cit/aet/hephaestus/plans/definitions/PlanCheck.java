package de.tum.cit.aet.hephaestus.plans.definitions;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

/** The one check of a plan. It calls no model and reads no stored data. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PlanCheck {
    private static final int LONGEST_PLAN_IN_YEARS = 2;
    private static final int FIRST_YEAR = 2000;
    private static final int LAST_YEAR = 2100;

    private final Validator validator;

    /** @param field the place in the document, such as {@code milestones[1].date} */
    @Schema(name = "MentoringPlanProblem")
    record Problem(@NonNull String field, @NonNull String message) {}

    /** Everything that must change before the plan can be used, or nothing. */
    List<Problem> problems(PlanDocument plan) {
        var fields = validator.validate(plan).stream()
                .map(violation -> new Problem(violation.getPropertyPath().toString(), violation.getMessage()))
                .sorted(Comparator.comparing(Problem::field).thenComparing(Problem::message))
                .toList();
        // The rules below compare fields, so each field must be there and in its range first.
        return fields.isEmpty() ? betweenFields(plan) : fields;
    }

    private static List<Problem> betweenFields(PlanDocument plan) {
        // The dates below are counted from the start. Near the last date that Java knows, that would fail.
        if (plan.startsOn().getYear() < FIRST_YEAR || plan.startsOn().getYear() > LAST_YEAR) {
            return List.of(new Problem("startsOn", "Choose a start between the years 2000 and 2100."));
        }
        var problems = new ArrayList<Problem>();
        if (plan.endsOn().isBefore(plan.startsOn())) {
            problems.add(new Problem("endsOn", "The plan must not end before it starts."));
        } else if (plan.endsOn().isAfter(plan.startsOn().plusYears(LONGEST_PLAN_IN_YEARS))) {
            problems.add(new Problem("endsOn", "A plan can last at most two years."));
        }
        var milestones = new HashSet<String>();
        for (int i = 0; i < plan.milestones().size(); i++) {
            var milestone = plan.milestones().get(i);
            String field = "milestones[" + i + "]";
            if (!milestones.add(milestone.key())) {
                problems.add(new Problem(field + ".key", "Another milestone has this key."));
            }
            if ((milestone.date() == null) == (milestone.daysAfterJoining() == null)) {
                problems.add(
                        new Problem(field, "Give the milestone a date or a number of days after joining, not both."));
            } else if (milestone.date() != null
                    && (milestone.date().isBefore(plan.startsOn())
                            || milestone.date().isAfter(plan.endsOn()))) {
                problems.add(new Problem(
                        field + ".date", "The milestone must be between the start and the end of the plan."));
            } else if (milestone.daysAfterJoining() != null
                    && plan.startsOn()
                            .plusDays(milestone.daysAfterJoining().longValueExact())
                            .isAfter(plan.endsOn())) {
                problems.add(new Problem(
                        field + ".daysAfterJoining", "The plan ends before anybody can reach this milestone."));
            }
        }
        var moments = new HashSet<String>();
        for (int i = 0; i < plan.moments().size(); i++) {
            var moment = plan.moments().get(i);
            String field = "moments[" + i + "]";
            if (!moments.add(moment.key())) {
                problems.add(new Problem(field + ".key", "Another moment has this key."));
            }
            if (moment instanceof PlanDocument.AroundMilestone around && !milestones.contains(around.milestone())) {
                problems.add(new Problem(
                        field + ".milestone",
                        "No milestone has this key. Choose one of: "
                                + milestones.stream().sorted().collect(Collectors.joining(", ")) + "."));
            }
        }
        return List.copyOf(problems);
    }
}
