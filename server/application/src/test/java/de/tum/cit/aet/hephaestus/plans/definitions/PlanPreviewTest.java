package de.tum.cit.aet.hephaestus.plans.definitions;

import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.MERGED;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.nine;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.plan;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument.AroundMilestone;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument.Weekly;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanPreview.InventedPerson;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanPreview.Step;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanPreview.Timeline;
import de.tum.cit.aet.hephaestus.plans.definitions.SpeakFirst.Silence;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PlanPreviewTest {
    @Test
    void shouldShowTheSamePlanForFourInventedPeople() {
        var release = new Step(nine("2027-02-02"), "before-release", "release", null);

        assertThat(PlanPreview.of(plan()))
                .containsExactly(
                        new Timeline(
                                InventedPerson.ON_TIME,
                                List.of(new Step(nine("2027-01-12"), "before-merged", "merged", null), release)),
                        new Timeline(
                                InventedPerson.DONE_EARLY,
                                List.of(
                                        new Step(nine("2027-01-12"), "before-merged", "merged", Silence.MILESTONE_DONE),
                                        release)),
                        new Timeline(
                                InventedPerson.NEEDS_MORE_TIME,
                                List.of(new Step(nine("2027-01-15"), "before-merged", "merged", null), release)),
                        new Timeline(
                                InventedPerson.ONLY_WHEN_ASKED,
                                List.of(
                                        new Step(nine("2027-01-12"), "before-merged", "merged", Silence.NO_YES),
                                        new Step(nine("2027-02-02"), "before-release", "release", Silence.NO_YES))));
    }

    @Test
    void shouldWriteAtMostOnceADayAndWaitForTheEndOfTheQuietHours() {
        var plan = plan(
                List.of(MERGED),
                List.of(
                        new AroundMilestone(
                                "evening", "merged", BigDecimal.valueOf(-3), LocalTime.of(23, 0), "Look back."),
                        new AroundMilestone(
                                "morning", "merged", BigDecimal.valueOf(-2), LocalTime.of(9, 0), "Look ahead.")));

        assertThat(PlanPreview.of(plan).getFirst().steps())
                .containsExactly(
                        new Step(Instant.parse("2027-01-13T07:00:00Z"), "evening", "merged", null),
                        new Step(nine("2027-01-13"), "morning", "merged", Silence.WROTE_TODAY));
    }

    @Test
    void shouldShowHelpAfterAMilestoneOnlyForThePersonWhoIsNotDone() {
        var plan = plan(
                List.of(MERGED),
                List.of(new AroundMilestone(
                        "after", "merged", BigDecimal.valueOf(1), LocalTime.of(9, 0), "Catch up.")));

        assertThat(PlanPreview.of(plan))
                .extracting(timeline -> timeline.steps().getFirst().silence())
                .containsExactly(Silence.MILESTONE_DONE, Silence.MILESTONE_DONE, null, Silence.NO_YES);
    }

    @Test
    void shouldShowAWeeklyMomentThatBelongsToNoMilestone() {
        var plan = plan(
                List.of(MERGED),
                List.of(new Weekly("friday", DayOfWeek.FRIDAY, LocalTime.of(9, 0), "Look back on the week.")));

        assertThat(PlanPreview.of(plan).getFirst().steps())
                .hasSize(6)
                .startsWith(new Step(nine("2027-01-08"), "friday", null, null))
                .allMatch(step -> step.silence() == null);
    }

    @Test
    void shouldShowTheStepsInTheOrderOfTimeWhenOneWaitedForTheMorning() {
        var plan = plan(
                List.of(MERGED),
                List.of(
                        new Weekly("tuesday", DayOfWeek.TUESDAY, LocalTime.of(22, 0), "Look back."),
                        new AroundMilestone(
                                "night", "merged", BigDecimal.valueOf(-3), LocalTime.of(23, 0), "Look ahead.")));

        assertThat(PlanPreview.of(plan).get(1).steps())
                .startsWith(
                        new Step(Instant.parse("2027-01-06T07:00:00Z"), "tuesday", null, null),
                        new Step(Instant.parse("2027-01-12T22:00:00Z"), "night", "merged", Silence.MILESTONE_DONE),
                        new Step(Instant.parse("2027-01-13T07:00:00Z"), "tuesday", null, null));
    }
}
