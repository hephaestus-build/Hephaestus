package de.tum.cit.aet.hephaestus.plans.programs;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What one person decided about one program. It changes how Hephaestus helps this person, never the program.
 *
 * @param joinedOn when the person joined the workspace
 * @param addedOn when an admin named the person in a program for named people, or null
 * @param saidYes whether Hephaestus may write first about this program. Without an answer it is false.
 */
public record PersonProgram(
        LocalDate joinedOn, @Nullable LocalDate addedOn, boolean saidYes, Map<String, OwnStep> steps) {
    public PersonProgram {
        steps = Map.copyOf(steps);
    }

    public OwnStep step(String key) {
        return steps.getOrDefault(key, OwnStep.UNCHANGED);
    }

    /**
     * @param daysLater kept as a difference, not as a date. Thus, it moves along when the step of the program moves.
     */
    public record OwnStep(
            int daysLater, boolean leftOut, @Nullable Instant doneAt) {
        static final OwnStep UNCHANGED = new OwnStep(0, false, null);
    }
}
