package de.tum.cit.aet.hephaestus.mentoring.plans;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What one person decided about one plan. It changes how Hephaestus helps this person, never the plan.
 *
 * @param saidYes whether Hephaestus may write first about this plan. Without an answer it is false.
 */
record PersonPlan(LocalDate joinedOn, boolean saidYes, Map<String, OwnMilestone> milestones) {
    PersonPlan {
        milestones = Map.copyOf(milestones);
    }

    OwnMilestone milestone(String key) {
        return milestones.getOrDefault(key, OwnMilestone.UNCHANGED);
    }

    /**
     * @param daysLater kept as a difference, not as a date. Thus, it moves along when the milestone of the plan moves.
     */
    record OwnMilestone(
            int daysLater, boolean leftOut, @Nullable Instant doneAt) {
        static final OwnMilestone UNCHANGED = new OwnMilestone(0, false, null);
    }
}
