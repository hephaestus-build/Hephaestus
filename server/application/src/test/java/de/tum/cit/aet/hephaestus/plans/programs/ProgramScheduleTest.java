package de.tum.cit.aet.hephaestus.plans.programs;

import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.MERGED;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.RELEASE;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.START;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.before;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.nine;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.program;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.yes;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.plans.programs.PersonProgram.OwnStep;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument.AroundStep;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument.Step;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument.Weekly;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramSchedule.DueMoment;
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
class ProgramScheduleTest {
    private static final PersonProgram LATER = yes(Map.of("merged", new OwnStep(3, false, null)));

    @Test
    void shouldMoveThePersonsLaterDateWhenTheStepMoves() {
        var moved = new Step("merged", "First change merged", LocalDate.of(2027, 1, 20), null);

        var before = ProgramSchedule.moments(program(List.of(MERGED), List.of(before("merged", 3))), LATER);
        var after = ProgramSchedule.moments(program(List.of(moved), List.of(before("merged", 3))), LATER);

        assertThat(before).extracting(DueMoment::at).containsExactly(nine("2027-01-15"));
        assertThat(after).extracting(DueMoment::at).containsExactly(nine("2027-01-20"));
        assertThat(after)
                .extracting(DueMoment::occasion)
                .isEqualTo(before.stream().map(DueMoment::occasion).toList());
    }

    @Test
    void shouldCountDaysFromTheLatestOfTheStartOfTheProgramJoiningAndBeingAdded() {
        var settled = new Step("settled", "Settled in", null, BigDecimal.valueOf(10));
        var program = program(List.of(settled), List.of(before("settled", 1)));

        assertThat(ProgramSchedule.moments(program, joined(START.minusYears(1))))
                .extracting(DueMoment::at)
                .containsExactly(nine("2027-01-13"));
        assertThat(ProgramSchedule.moments(program, joined(LocalDate.of(2027, 1, 11))))
                .extracting(DueMoment::at)
                .containsExactly(nine("2027-01-20"));
        var added = new PersonProgram(LocalDate.of(2027, 1, 11), LocalDate.of(2027, 1, 18), true, Map.of());
        assertThat(ProgramSchedule.moments(program, added))
                .extracting(DueMoment::at)
                .containsExactly(nine("2027-01-27"));
    }

    @Test
    void shouldGiveNoMomentFromBeforeThePersonJoinedOrAfterTheProgramEnds() {
        assertThat(ProgramSchedule.moments(program(), joined(LocalDate.of(2027, 1, 13))))
                .extracting(DueMoment::occasion)
                .containsExactly("before-release");
        assertThat(ProgramSchedule.moments(program(List.of(RELEASE), List.of(before("release", -10))), yes(Map.of())))
                .isEmpty();
    }

    @Test
    void shouldKeepTheHelpWhenThePersonsLaterDaysPassTheEndOfTheProgram() {
        var later = yes(Map.of("release", new OwnStep(30, false, null)));

        assertThat(ProgramSchedule.moments(program(List.of(RELEASE), List.of(before("release", 3))), later))
                .extracting(DueMoment::at)
                .containsExactly(nine("2027-03-04"));
    }

    @Test
    void shouldPutTheEarliestMomentFirstWhateverTheOrderInTheProgram() {
        var program = program(
                List.of(MERGED, RELEASE),
                List.of(
                        before("release", 3),
                        new AroundStep("b", "merged", BigDecimal.valueOf(-3), LocalTime.of(9, 0), "Help."),
                        new AroundStep("a", "merged", BigDecimal.valueOf(-3), LocalTime.of(9, 0), "Help.")));

        assertThat(ProgramSchedule.moments(program, yes(Map.of())))
                .extracting(DueMoment::occasion)
                .containsExactly("a", "b", "before-release");
    }

    @Test
    void shouldKeepTheLocalTimeOfAWeeklyMomentWhenTheClocksChange() {
        var weekly = new Weekly("sunday", DayOfWeek.SUNDAY, LocalTime.of(9, 0), "Look back.");
        var program = new ProgramDocument(
                "Spring",
                "Keep going.",
                LocalDate.of(2027, 3, 21),
                LocalDate.of(2027, 3, 28),
                ProgramFixtures.BERLIN,
                List.of(new Step("end", "End", LocalDate.of(2027, 3, 28), null)),
                List.of(weekly));

        assertThat(ProgramSchedule.moments(program, new PersonProgram(LocalDate.of(2027, 3, 21), null, true, Map.of())))
                .containsExactly(
                        new DueMoment("sunday@2027-03-21", "sunday", null, Instant.parse("2027-03-21T08:00:00Z")),
                        new DueMoment("sunday@2027-03-28", "sunday", null, Instant.parse("2027-03-28T07:00:00Z")));
    }

    private static PersonProgram joined(LocalDate day) {
        return new PersonProgram(day, null, true, Map.of());
    }
}
