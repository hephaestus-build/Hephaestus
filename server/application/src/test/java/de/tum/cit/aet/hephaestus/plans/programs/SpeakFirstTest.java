package de.tum.cit.aet.hephaestus.plans.programs;

import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.nine;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.yes;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.plans.programs.PersonProgram.OwnStep;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramSchedule.DueMoment;
import de.tum.cit.aet.hephaestus.plans.programs.SpeakFirst.Answer;
import de.tum.cit.aet.hephaestus.plans.programs.SpeakFirst.Facts;
import de.tum.cit.aet.hephaestus.plans.programs.SpeakFirst.Silence;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class SpeakFirstTest {
    private static final Instant DUE = nine("2027-01-12");
    private static final DueMoment MOMENT = new DueMoment("before-merged", "before-merged", "merged", DUE);
    private static final PersonProgram YES = yes(Map.of());

    @Test
    void shouldSpeakToAPersonWhoSaidYes() {
        assertThat(SpeakFirst.decide(MOMENT, YES, at(DUE))).isEqualTo(new Answer.Speak());
    }

    @Test
    void shouldStaySilentWithoutAYesWhateverElseHolds() {
        var noAnswer = new PersonProgram(ProgramFixtures.START, null, false, Map.of());

        assertThat(SpeakFirst.decide(MOMENT, noAnswer, at(DUE))).isEqualTo(silent(Silence.NO_YES));
        assertThat(SpeakFirst.decide(MOMENT, noAnswer, new Facts(DUE, false, DUE.plusSeconds(60), false, false)))
                .isEqualTo(silent(Silence.NO_YES));
    }

    @Test
    void shouldStaySilentAboutAStepThatIsDoneOrLeftOut() {
        assertThat(SpeakFirst.decide(MOMENT, own(new OwnStep(0, false, DUE)), at(DUE)))
                .isEqualTo(silent(Silence.STEP_DONE));
        assertThat(SpeakFirst.decide(MOMENT, own(new OwnStep(0, true, null)), at(DUE)))
                .isEqualTo(silent(Silence.STEP_LEFT_OUT));
        assertThat(SpeakFirst.decide(MOMENT, own(new OwnStep(0, false, DUE.plusSeconds(1))), at(DUE)))
                .isEqualTo(new Answer.Speak());
    }

    @Test
    void shouldStaySilentWhilePausedUnreadOrAlreadyWrittenToday() {
        assertThat(SpeakFirst.decide(MOMENT, YES, new Facts(DUE, true, null, false, false)))
                .isEqualTo(silent(Silence.PAUSED));
        assertThat(SpeakFirst.decide(MOMENT, YES, new Facts(DUE, false, null, true, false)))
                .isEqualTo(silent(Silence.UNREAD_MESSAGE));
        assertThat(SpeakFirst.decide(MOMENT, YES, new Facts(DUE, false, null, false, true)))
                .isEqualTo(silent(Silence.WROTE_TODAY));
    }

    @Test
    void shouldMissAMomentThatIsTooLongAgoInsteadOfWaiting() {
        var lastChance = DUE.plus(Duration.ofHours(12));

        assertThat(SpeakFirst.decide(MOMENT, YES, at(lastChance))).isEqualTo(new Answer.Speak());
        assertThat(SpeakFirst.decide(MOMENT, YES, at(lastChance.plusSeconds(1))))
                .isEqualTo(silent(Silence.MISSED));
        assertThat(SpeakFirst.decide(
                        MOMENT,
                        YES,
                        new Facts(lastChance.plusSeconds(1), false, DUE.plusSeconds(90_000), false, false)))
                .isEqualTo(silent(Silence.MISSED));
    }

    @Test
    void shouldWaitUntilTheQuietHoursEnd() {
        assertThat(SpeakFirst.decide(MOMENT, YES, new Facts(DUE, false, DUE.plusSeconds(3600), false, false)))
                .isEqualTo(new Answer.Wait(DUE.plusSeconds(3600)));
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {
                "22:00, 08:00, 2027-01-12T20:59:59Z, -",
                "22:00, 08:00, 2027-01-12T21:00:00Z, 2027-01-13T07:00:00Z",
                "22:00, 08:00, 2027-01-13T06:59:59Z, 2027-01-13T07:00:00Z",
                "22:00, 08:00, 2027-01-13T07:00:00Z, -",
                "12:00, 13:00, 2027-01-13T11:30:00Z, 2027-01-13T12:00:00Z",
                "12:00, 13:00, 2027-01-13T12:00:00Z, -",
                "00:00, 00:00, 2027-01-13T12:00:00Z, -",
                "22:00, 08:00, 2027-03-27T22:00:00Z, 2027-03-28T06:00:00Z",
                "22:00, 02:30, 2027-10-31T00:29:59Z, 2027-10-31T00:30:00Z",
                "22:00, 02:30, 2027-10-31T01:10:00Z, -",
            })
    void shouldKnowWhenTheQuietHoursEnd(LocalTime start, LocalTime end, Instant now, Instant until) {
        assertThat(new QuietHours(start, end, ProgramFixtures.BERLIN).endAfter(now))
                .isEqualTo(until);
    }

    private static PersonProgram own(OwnStep step) {
        return yes(Map.of("merged", step));
    }

    private static Facts at(Instant now) {
        return new Facts(now, false, null, false, false);
    }

    private static Answer silent(Silence reason) {
        return new Answer.Silent(reason);
    }
}
