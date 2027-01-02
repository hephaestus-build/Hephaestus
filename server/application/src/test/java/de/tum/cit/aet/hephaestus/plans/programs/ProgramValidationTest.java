package de.tum.cit.aet.hephaestus.plans.programs;

import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.BERLIN;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.END;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.MERGED;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.START;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.before;
import static de.tum.cit.aet.hephaestus.plans.programs.ProgramFixtures.program;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument.Step;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramValidation.Problem;
import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ProgramValidationTest {
    private final ProgramValidation validation =
            new ProgramValidation(Validation.buildDefaultValidatorFactory().getValidator());
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void shouldFindNothingInAProgramThatCanBeUsed() {
        assertThat(problems(program())).isEmpty();
    }

    @Test
    void shouldReadTheSameProgramBackFromItsJson() {
        var program = json.readValue(EVERY_FIELD, ProgramDocument.class);

        assertThat(problems(program)).isEmpty();
        assertThat(json.readTree(json.writeValueAsString(program))).isEqualTo(json.readTree(EVERY_FIELD));
    }

    @Test
    void shouldNameEachEmptyFieldWhenNothingIsFilledIn() {
        var program = json.readValue(
                "{\"steps\":[null,{}],\"moments\":[{\"type\":\"WEEKLY\"},{\"type\":\"AROUND_STEP\"}]}",
                ProgramDocument.class);

        assertThat(problems(program))
                .extracting(Problem::field)
                .contains("name", "purpose", "startsOn", "endsOn", "timeZone", "steps[1].key", "steps[1].name")
                .contains("moments[0].key", "moments[0].day", "moments[0].time", "moments[0].help")
                .contains("moments[1].step", "moments[1].days")
                .anyMatch(field -> field.startsWith("steps[0]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"purpose", "dueAfterDays", "days", "day"})
    void shouldRefuseAFieldThatTheProgramDoesNotHave(String field) {
        String misspelled = EVERY_FIELD.replace("\"" + field + "\":", "\"" + field + "x\":");

        assertThatThrownBy(() -> json.readValue(misspelled, ProgramDocument.class))
                .hasMessageContaining("A program has no field " + field + "x.");
    }

    @Test
    void shouldRefuseDaysThatAreNoWholeNumber() {
        String halfDays = EVERY_FIELD
                .replace("\"days\": -3", "\"days\": -0.5")
                .replace("\"dueAfterDays\": 14", "\"dueAfterDays\": 0.5");

        assertThat(problems(json.readValue(halfDays, ProgramDocument.class)))
                .containsExactly(
                        new Problem("moments[0].days", "Use a whole number of days."),
                        new Problem("steps[1].dueAfterDays", "Use a whole number of days."));
    }

    @Test
    void shouldRefuseDaysThatAreTooFarAway() {
        String farAway = EVERY_FIELD
                .replace("\"days\": -3", "\"days\": 1e400")
                .replace("\"dueAfterDays\": 14", "\"dueAfterDays\": 731");

        assertThat(problems(json.readValue(farAway, ProgramDocument.class)))
                .containsExactly(
                        new Problem("moments[0].days", "Use at most 60 days after the step."),
                        new Problem("steps[1].dueAfterDays", "Use at most 730 days."));
    }

    @Test
    void shouldRefuseAStartOutsideTheYearsOfAProgram() {
        for (var start : List.of(LocalDate.MIN, LocalDate.of(1999, 12, 31), LocalDate.of(2101, 1, 1), LocalDate.MAX)) {
            var step = new Step("merged", "First change merged", start, null);
            var program = new ProgramDocument("Name", "Goal", start, start, BERLIN, List.of(step), List.of());

            assertThat(problems(program))
                    .containsExactly(new Problem("startsOn", "Choose a start between the years 2000 and 2100."));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Merged", "first merge", "merged@2027", "-merged", ""})
    void shouldRefuseAKeyThatOtherRecordsCannotPointAt(String key) {
        var step = new Step(key, "First change merged", START, null);

        assertThat(problems(program(List.of(step), List.of(before("merged", 1)))))
                .extracting(Problem::field)
                .containsExactly("steps[0].key");
    }

    @Test
    void shouldRefuseTextsAndListsThatAreTooLarge() {
        var program = new ProgramDocument(
                "n".repeat(121),
                "g".repeat(2001),
                START,
                END,
                BERLIN,
                Collections.nCopies(31, MERGED),
                Collections.nCopies(21, before("merged", 61)));

        assertThat(problems(program))
                .extracting(Problem::field)
                .contains("name", "purpose", "steps", "moments", "moments[0].days");
    }

    @Test
    void shouldRefuseAProgramThatEndsBeforeItStartsOrLastsTooLong() {
        assertThat(lasting(START.minusDays(1))).extracting(Problem::field).contains("endsOn");
        assertThat(lasting(START.plusYears(2).plusDays(1)))
                .containsExactly(new Problem("endsOn", "A program can last at most two years."));
        assertThat(lasting(START.plusYears(2))).isEmpty();
    }

    @Test
    void shouldRefuseAStepWithoutOneClearDateInsideTheProgram() {
        var neither = new Step("neither", "Neither", null, null);
        var both = new Step("both", "Both", START, BigDecimal.valueOf(3));
        var outside = new Step("outside", "Outside", END.plusDays(1), null);
        var lastDay = new Step("last-day", "Last day", END, null);
        var never = new Step("never", "Never", null, BigDecimal.valueOf(42));
        var justInTime = new Step("just-in-time", "Just in time", null, BigDecimal.valueOf(41));

        assertThat(problems(program(List.of(neither, both, outside, lastDay, never, justInTime), List.of())))
                .containsExactly(
                        new Problem("steps[0]", "Give the step a due date or a number of days."),
                        new Problem("steps[1]", "Give the step a due date or a number of days, not both."),
                        new Problem(
                                "steps[2].dueOn", "The due date must be between the start and the end of the program."),
                        new Problem("steps[4].dueAfterDays", "The program ends before this step is due."));
    }

    /** An admin corrects everything in one round, and nothing is compared with a field that is missing. */
    @Test
    void shouldNameWhatIsWrongBetweenFieldsBesideTheFieldsThatAreMissing() {
        var program = json.readValue("""
                {"name": "Name", "purpose": "Goal", "startsOn": "2027-01-04", "timeZone": "Europe/Berlin",
                 "steps": [
                   {"key": "first", "name": "First"},
                   {"key": "second", "name": "Second", "dueOn": "2040-01-01"},
                   {"key": "merged", "dueOn": "2027-01-15"}],
                 "moments": [
                   {"type": "AROUND_STEP", "key": "before", "step": "gone", "days": -1, "time": "09:00", "help": "Help."}]}
                """, ProgramDocument.class);

        assertThat(validation.problems(program, Map.of("merged", MERGED.name())))
                .extracting(Problem::field)
                .containsExactly("endsOn", "steps[2].name", "steps[0]", "moments[0].step");
    }

    @Test
    void shouldRefuseAKeyThatIsUsedTwiceAndAMomentWithoutItsStep() {
        assertThat(problems(program(
                        List.of(MERGED, MERGED), List.of(before("merged", 3), before("merged", 1), before("gone", 1)))))
                .containsExactly(
                        new Problem("steps[1].key", "Another step has this key."),
                        new Problem("moments[1].key", "Another moment has this key."),
                        new Problem("moments[2].step", "No step has this key. Choose one of: merged."));
    }

    @Test
    void shouldRefuseAnotherMeaningForAStepThatPeopleAlreadyHave() {
        var published = Map.of("merged", MERGED.name(), "gone", "Talk to your buddy");
        var moved = new Step("merged", MERGED.name(), START, null);
        var other = new Step("merged", "First test written", START, null);
        var reused = new Step("gone", "Write a test", START, null);

        assertThat(validation.problems(program(List.of(moved), List.of()), published))
                .isEmpty();
        assertThat(validation.problems(program(List.of(other, reused), List.of()), published))
                .extracting(Problem::field)
                .containsExactly("steps[0].name", "steps[1].name");
    }

    private List<Problem> problems(ProgramDocument program) {
        return validation.problems(program, Map.of());
    }

    private List<Problem> lasting(LocalDate endsOn) {
        var step = new Step("merged", "First change merged", START, null);
        return problems(new ProgramDocument(
                "First release", "Ship a first version.", START, endsOn, BERLIN, List.of(step), List.of()));
    }

    private static final String EVERY_FIELD = """
            {
              "name": "First release",
              "purpose": "Ship a first version that others can try.",
              "startsOn": "2027-01-04",
              "endsOn": "2027-02-14",
              "timeZone": "Europe/Berlin",
              "steps": [
                {"key": "merged", "name": "First change merged", "dueOn": "2027-01-15", "dueAfterDays": null},
                {"key": "settled", "name": "Settled in", "dueOn": null, "dueAfterDays": 14}
              ],
              "moments": [
                {"type": "AROUND_STEP", "key": "before-merged", "step": "merged", "days": -3,
                 "time": "09:00:00", "help": "Find the smallest next step."},
                {"type": "WEEKLY", "key": "monday", "day": "MONDAY", "time": "09:30:00", "help": "Plan the week."}
              ]
            }
            """;
}
