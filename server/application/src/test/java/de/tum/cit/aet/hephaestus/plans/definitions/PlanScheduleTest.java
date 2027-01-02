package de.tum.cit.aet.hephaestus.plans.definitions;

import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.MERGED;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.RELEASE;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.START;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.before;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.nine;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.plan;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.yes;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.plans.definitions.PersonPlan.OwnMilestone;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument.AroundMilestone;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument.Milestone;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument.Weekly;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanSchedule.DueMoment;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PlanScheduleTest {
    private static final PersonPlan LATER = yes(Map.of("merged", new OwnMilestone(3, false, null)));

    @Test
    void shouldMoveThePersonsLaterDateWhenTheMilestoneMoves() {
        var moved = new Milestone("merged", "First change merged", LocalDate.of(2027, 1, 20), null);

        var before = PlanSchedule.moments(plan(List.of(MERGED), List.of(before("merged", 3))), LATER);
        var after = PlanSchedule.moments(plan(List.of(moved), List.of(before("merged", 3))), LATER);

        assertThat(before).extracting(DueMoment::at).containsExactly(nine("2027-01-15"));
        assertThat(after).extracting(DueMoment::at).containsExactly(nine("2027-01-20"));
        assertThat(after)
                .extracting(DueMoment::occasion)
                .isEqualTo(before.stream().map(DueMoment::occasion).toList());
    }

    @Test
    void shouldCountDaysAfterJoiningFromTheLaterOfJoiningAndTheStartOfThePlan() {
        var settled = new Milestone("settled", "Settled in", null, BigDecimal.valueOf(10));
        var plan = plan(List.of(settled), List.of(before("settled", 1)));

        assertThat(PlanSchedule.moments(plan, joined(START.minusYears(1))))
                .extracting(DueMoment::at)
                .containsExactly(nine("2027-01-13"));
        assertThat(PlanSchedule.moments(plan, joined(LocalDate.of(2027, 1, 11))))
                .extracting(DueMoment::at)
                .containsExactly(nine("2027-01-20"));
    }

    @Test
    void shouldGiveNoMomentFromBeforeThePersonJoinedOrAfterThePlanEnds() {
        assertThat(PlanSchedule.moments(plan(), joined(LocalDate.of(2027, 1, 13))))
                .extracting(DueMoment::occasion)
                .containsExactly("before-release");
        assertThat(PlanSchedule.moments(plan(List.of(RELEASE), List.of(before("release", -10))), yes(Map.of())))
                .isEmpty();
    }

    @Test
    void shouldKeepTheHelpWhenThePersonsLaterDaysPassTheEndOfThePlan() {
        var later = yes(Map.of("release", new OwnMilestone(30, false, null)));

        assertThat(PlanSchedule.moments(plan(List.of(RELEASE), List.of(before("release", 3))), later))
                .extracting(DueMoment::at)
                .containsExactly(nine("2027-03-04"));
    }

    @Test
    void shouldPutTheEarliestMomentFirstWhateverTheOrderInThePlan() {
        var plan = plan(
                List.of(MERGED, RELEASE),
                List.of(
                        before("release", 3),
                        new AroundMilestone("b", "merged", BigDecimal.valueOf(-3), LocalTime.of(9, 0), "Help."),
                        new AroundMilestone("a", "merged", BigDecimal.valueOf(-3), LocalTime.of(9, 0), "Help.")));

        assertThat(PlanSchedule.moments(plan, yes(Map.of())))
                .extracting(DueMoment::occasion)
                .containsExactly("a", "b", "before-release");
    }

    @Test
    void shouldKeepTheLocalTimeOfAWeeklyMomentWhenTheClocksChange() {
        var weekly = new Weekly("sunday", DayOfWeek.SUNDAY, LocalTime.of(9, 0), "Look back.");
        var plan = new PlanDocument(
                "Spring",
                "Keep going.",
                LocalDate.of(2027, 3, 21),
                LocalDate.of(2027, 3, 28),
                Plans.BERLIN,
                List.of(new Milestone("end", "End", LocalDate.of(2027, 3, 28), null)),
                List.of(weekly));

        assertThat(PlanSchedule.moments(plan, new PersonPlan(LocalDate.of(2027, 3, 21), true, Map.of())))
                .containsExactly(
                        new DueMoment("sunday@2027-03-21", "sunday", null, Instant.parse("2027-03-21T08:00:00Z")),
                        new DueMoment("sunday@2027-03-28", "sunday", null, Instant.parse("2027-03-28T07:00:00Z")));
    }

    private static PersonPlan joined(LocalDate day) {
        return new PersonPlan(day, true, Map.of());
    }
}
