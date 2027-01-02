package de.tum.cit.aet.hephaestus.plans.definitions;

import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.BERLIN;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.END;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.MERGED;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.START;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.before;
import static de.tum.cit.aet.hephaestus.plans.definitions.Plans.plan;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.plans.definitions.PlanCheck.Problem;
import de.tum.cit.aet.hephaestus.plans.definitions.PlanDocument.Milestone;
import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class PlanCheckTest {
    private final PlanCheck check =
            new PlanCheck(Validation.buildDefaultValidatorFactory().getValidator());
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void shouldFindNothingInAPlanThatCanBeUsed() {
        assertThat(check.problems(plan())).isEmpty();
    }

    @Test
    void shouldReadTheSamePlanBackFromItsJson() {
        var plan = json.readValue(EVERY_FIELD, PlanDocument.class);

        assertThat(check.problems(plan)).isEmpty();
        assertThat(json.readTree(json.writeValueAsString(plan))).isEqualTo(json.readTree(EVERY_FIELD));
    }

    @Test
    void shouldNameEachEmptyFieldWhenNothingIsFilledIn() {
        var plan = json.readValue(
                "{\"milestones\":[null,{}],\"moments\":[{\"type\":\"WEEKLY\"},{\"type\":\"AROUND_MILESTONE\"}]}",
                PlanDocument.class);

        assertThat(check.problems(plan))
                .extracting(Problem::field)
                .contains("name", "goal", "startsOn", "endsOn", "timeZone", "milestones[1].key", "milestones[1].name")
                .contains("moments[0].key", "moments[0].day", "moments[0].time", "moments[0].help")
                .contains("moments[1].milestone", "moments[1].days")
                .anyMatch(field -> field.startsWith("milestones[0]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"goal", "daysAfterJoining", "days", "day"})
    void shouldRefuseAFieldThatThePlanDoesNotHave(String field) {
        String misspelled = EVERY_FIELD.replace("\"" + field + "\":", "\"" + field + "x\":");

        assertThatThrownBy(() -> json.readValue(misspelled, PlanDocument.class))
                .hasMessageContaining("A plan has no field " + field + "x.");
    }

    @Test
    void shouldRefuseDaysThatAreNoWholeNumber() {
        String halfDays = EVERY_FIELD
                .replace("\"days\": -3", "\"days\": -0.5")
                .replace("\"daysAfterJoining\": 14", "\"daysAfterJoining\": 0.5");

        assertThat(check.problems(json.readValue(halfDays, PlanDocument.class)))
                .containsExactly(
                        new Problem("milestones[1].daysAfterJoining", "Use a whole number of days."),
                        new Problem("moments[0].days", "Use a whole number of days."));
    }

    @Test
    void shouldRefuseDaysThatAreTooFarAway() {
        String farAway = EVERY_FIELD
                .replace("\"days\": -3", "\"days\": 1e400")
                .replace("\"daysAfterJoining\": 14", "\"daysAfterJoining\": 731");

        assertThat(check.problems(json.readValue(farAway, PlanDocument.class)))
                .containsExactly(
                        new Problem("milestones[1].daysAfterJoining", "Use at most 730 days after joining."),
                        new Problem("moments[0].days", "Use at most 60 days after the milestone."));
    }

    @Test
    void shouldRefuseAStartOutsideTheYearsOfAPlan() {
        for (var start : List.of(LocalDate.MIN, LocalDate.of(1999, 12, 31), LocalDate.of(2101, 1, 1), LocalDate.MAX)) {
            var milestone = new Milestone("merged", "First change merged", start, null);
            var plan = new PlanDocument("Name", "Goal", start, start, BERLIN, List.of(milestone), List.of());

            assertThat(check.problems(plan))
                    .containsExactly(new Problem("startsOn", "Choose a start between the years 2000 and 2100."));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Merged", "first merge", "merged@2027", "-merged", ""})
    void shouldRefuseAKeyThatOtherRecordsCannotPointAt(String key) {
        var milestone = new Milestone(key, "First change merged", START, null);

        assertThat(check.problems(plan(List.of(milestone), List.of(before("merged", 1)))))
                .extracting(Problem::field)
                .containsExactly("milestones[0].key");
    }

    @Test
    void shouldRefuseTextsAndListsThatAreTooLarge() {
        var plan = new PlanDocument(
                "n".repeat(121),
                "g".repeat(2001),
                START,
                END,
                BERLIN,
                Collections.nCopies(31, MERGED),
                Collections.nCopies(21, before("merged", 61)));

        assertThat(check.problems(plan))
                .extracting(Problem::field)
                .contains("name", "goal", "milestones", "moments", "moments[0].days");
    }

    @Test
    void shouldRefuseAPlanThatEndsBeforeItStartsOrLastsTooLong() {
        assertThat(lasting(START.minusDays(1))).extracting(Problem::field).contains("endsOn");
        assertThat(lasting(START.plusYears(2).plusDays(1)))
                .containsExactly(new Problem("endsOn", "A plan can last at most two years."));
        assertThat(lasting(START.plusYears(2))).isEmpty();
    }

    @Test
    void shouldRefuseAMilestoneWithoutOneClearDateInsideThePlan() {
        var neither = new Milestone("neither", "Neither", null, null);
        var both = new Milestone("both", "Both", START, BigDecimal.valueOf(3));
        var outside = new Milestone("outside", "Outside", END.plusDays(1), null);
        var lastDay = new Milestone("last-day", "Last day", END, null);
        var never = new Milestone("never", "Never", null, BigDecimal.valueOf(42));
        var justInTime = new Milestone("just-in-time", "Just in time", null, BigDecimal.valueOf(41));

        assertThat(check.problems(plan(List.of(neither, both, outside, lastDay, never, justInTime), List.of())))
                .extracting(Problem::field)
                .containsExactly(
                        "milestones[0]", "milestones[1]", "milestones[2].date", "milestones[4].daysAfterJoining");
    }

    @Test
    void shouldRefuseAKeyThatIsUsedTwiceAndAMomentWithoutItsMilestone() {
        assertThat(check.problems(plan(
                        List.of(MERGED, MERGED), List.of(before("merged", 3), before("merged", 1), before("gone", 1)))))
                .containsExactly(
                        new Problem("milestones[1].key", "Another milestone has this key."),
                        new Problem("moments[1].key", "Another moment has this key."),
                        new Problem("moments[2].milestone", "No milestone has this key. Choose one of: merged."));
    }

    private List<Problem> lasting(LocalDate endsOn) {
        var milestone = new Milestone("merged", "First change merged", START, null);
        return check.problems(new PlanDocument(
                "First release", "Ship a first version.", START, endsOn, BERLIN, List.of(milestone), List.of()));
    }

    private static final String EVERY_FIELD = """
            {
              "name": "First release",
              "goal": "Ship a first version that others can try.",
              "startsOn": "2027-01-04",
              "endsOn": "2027-02-14",
              "timeZone": "Europe/Berlin",
              "milestones": [
                {"key": "merged", "name": "First change merged", "date": "2027-01-15", "daysAfterJoining": null},
                {"key": "settled", "name": "Settled in", "date": null, "daysAfterJoining": 14}
              ],
              "moments": [
                {"type": "AROUND_MILESTONE", "key": "before-merged", "milestone": "merged", "days": -3,
                 "time": "09:00:00", "help": "Find the smallest next step."},
                {"type": "WEEKLY", "key": "monday", "day": "MONDAY", "time": "09:30:00", "help": "Plan the week."}
              ]
            }
            """;
}
