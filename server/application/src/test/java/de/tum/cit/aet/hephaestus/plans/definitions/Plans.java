package de.tum.cit.aet.hephaestus.plans.definitions;

import de.tum.cit.aet.hephaestus.plans.definitions.PersonPlan.OwnMilestone;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument.AroundMilestone;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument.Milestone;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument.Moment;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/** One invented plan for the tests of this package: two milestones and a moment three days before each. */
final class Plans {
    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    static final LocalDate START = LocalDate.of(2027, 1, 4);
    static final LocalDate END = LocalDate.of(2027, 2, 14);
    static final Milestone MERGED = new Milestone("merged", "First change merged", LocalDate.of(2027, 1, 15), null);
    static final Milestone RELEASE = new Milestone("release", "Release others can try", LocalDate.of(2027, 2, 5), null);

    private Plans() {}

    static PlanDocument plan() {
        return plan(List.of(MERGED, RELEASE), List.of(before("merged", 3), before("release", 3)));
    }

    static PlanDocument plan(List<Milestone> milestones, List<Moment> moments) {
        return new PlanDocument(
                "First release", "Ship a first version that others can try.", START, END, BERLIN, milestones, moments);
    }

    static Moment before(String milestone, int days) {
        return new AroundMilestone(
                "before-" + milestone,
                milestone,
                BigDecimal.valueOf(-days),
                LocalTime.of(9, 0),
                "Find the smallest next step.");
    }

    static PersonPlan yes(Map<String, OwnMilestone> milestones) {
        return new PersonPlan(START, true, milestones);
    }

    /** Nine o'clock in Berlin, in winter. */
    static Instant nine(String date) {
        return Instant.parse(date + "T08:00:00Z");
    }
}
