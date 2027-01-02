package de.tum.cit.aet.hephaestus.plans.programs;

import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.MERGED;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.nine;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.program;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument.AroundStep;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument.Weekly;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramPreview.InventedPerson;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramPreview.PreviewMoment;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramPreview.Timeline;
import de.tum.cit.aet.hephaestus.plans.programs.SpeakFirst.Silence;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ProgramPreviewTest {
    @Test
    void shouldShowTheSameProgramForFourInventedPeople() {
        var release = new PreviewMoment(nine("2027-02-02"), "before-release", "release", null);

        assertThat(ProgramPreview.of(program()))
                .containsExactly(
                        new Timeline(
                                InventedPerson.ON_TIME,
                                List.of(
                                        new PreviewMoment(nine("2027-01-12"), "before-merged", "merged", null),
                                        release)),
                        new Timeline(
                                InventedPerson.DONE_EARLY,
                                List.of(
                                        new PreviewMoment(
                                                nine("2027-01-12"), "before-merged", "merged", Silence.STEP_DONE),
                                        release)),
                        new Timeline(
                                InventedPerson.NEEDS_MORE_TIME,
                                List.of(
                                        new PreviewMoment(nine("2027-01-15"), "before-merged", "merged", null),
                                        release)),
                        new Timeline(
                                InventedPerson.ONLY_WHEN_ASKED,
                                List.of(
                                        new PreviewMoment(
                                                nine("2027-01-12"), "before-merged", "merged", Silence.NO_YES),
                                        new PreviewMoment(
                                                nine("2027-02-02"), "before-release", "release", Silence.NO_YES))));
    }

    @Test
    void shouldWriteAtMostOnceADayAndWaitForTheEndOfTheQuietHours() {
        var program = program(
                List.of(MERGED),
                List.of(
                        new AroundStep("evening", "merged", BigDecimal.valueOf(-3), LocalTime.of(23, 0), "Look back."),
                        new AroundStep(
                                "morning", "merged", BigDecimal.valueOf(-2), LocalTime.of(9, 0), "Look ahead.")));

        assertThat(ProgramPreview.of(program).getFirst().moments())
                .containsExactly(
                        new PreviewMoment(Instant.parse("2027-01-13T07:00:00Z"), "evening", "merged", null),
                        new PreviewMoment(nine("2027-01-13"), "morning", "merged", Silence.WROTE_TODAY));
    }

    @Test
    void shouldShowHelpAfterAStepOnlyForThePersonWhoIsNotDone() {
        var program = program(
                List.of(MERGED),
                List.of(new AroundStep("after", "merged", BigDecimal.valueOf(1), LocalTime.of(9, 0), "Catch up.")));

        assertThat(ProgramPreview.of(program))
                .extracting(timeline -> timeline.moments().getFirst().silence())
                .containsExactly(Silence.STEP_DONE, Silence.STEP_DONE, null, Silence.NO_YES);
    }

    @Test
    void shouldShowAWeeklyMomentThatBelongsToNoStep() {
        var program = program(
                List.of(MERGED),
                List.of(new Weekly("friday", DayOfWeek.FRIDAY, LocalTime.of(9, 0), "Look back on the week.")));

        assertThat(ProgramPreview.of(program).getFirst().moments())
                .hasSize(6)
                .startsWith(new PreviewMoment(nine("2027-01-08"), "friday", null, null))
                .allMatch(moment -> moment.silence() == null);
    }

    @Test
    void shouldShowTheMomentsInTheOrderOfTimeWhenOneWaitedForTheMorning() {
        var program = program(
                List.of(MERGED),
                List.of(
                        new Weekly("tuesday", DayOfWeek.TUESDAY, LocalTime.of(22, 0), "Look back."),
                        new AroundStep("night", "merged", BigDecimal.valueOf(-3), LocalTime.of(23, 0), "Look ahead.")));

        assertThat(ProgramPreview.of(program).get(1).moments())
                .startsWith(
                        new PreviewMoment(Instant.parse("2027-01-06T07:00:00Z"), "tuesday", null, null),
                        new PreviewMoment(Instant.parse("2027-01-12T22:00:00Z"), "night", "merged", Silence.STEP_DONE),
                        new PreviewMoment(Instant.parse("2027-01-13T07:00:00Z"), "tuesday", null, null));
    }
}
