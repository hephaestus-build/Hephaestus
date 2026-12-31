package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.calibration.cases.Expectations;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.dto.CalibrationDTO.AboutDTO;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory.Report;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class TestReadingTest {
    private static final UUID CASE = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {
                "MET, true, NOT_MET, MET, NOW_RIGHT",
                "MET, true, MET, NOT_MET, NOW_WRONG",
                "MET, true, MET, MET, STILL_RIGHT",
                "MET, true, NOT_MET, DOES_NOT_APPLY, STILL_WRONG",
                "MET, false, -, MET, RIGHT",
                "MET, false, -, NOT_MET, WRONG",
                "-, true, MET, MET, NO_EXPECTED_ANSWER",
                "MET, true, -, MET, INCOMPLETE",
                "MET, true, MET, -, INCOMPLETE",
                "MET, false, -, -, INCOMPLETE",
            })
    void shouldReadATestedVersionBesideTheVersionInUse(
            @Nullable String expected,
            boolean inUse,
            @Nullable String before,
            @Nullable String after,
            TestReading reading) {
        assertThat(TestReading.of(expected, inUse, before, after)).isEqualTo(reading);
    }

    private static Report report(Map<String, String> outcomes) {
        return new Report(
                UUID.randomUUID(),
                UUID.randomUUID(),
                CASE,
                Instant.EPOCH,
                "default",
                "7",
                "d",
                JsonMapper.builder().build().createObjectNode(),
                "COMPLETE",
                outcomes,
                Map.of(),
                List.of(),
                List.of(),
                null);
    }

    private static Expectations.Expectation expectation(
            @Nullable Long account, @Nullable String role, ResultOutcome o) {
        return new Expectations.Expectation(
                new Expectations.Key(CASE, 3, account, role), 30, o, "The reason", "person", 1, 9L, Instant.EPOCH);
    }

    @Test
    void shouldNameEachTargetOfEitherTestAndOneRowWithoutAnyResult() {
        var before = report(Map.of("30/null/null", "MET"));
        var after = report(Map.of("30/null/null", "MET", "30/REVIEWER/42", "NOT_MET"));

        assertThat(TestTargets.of(before, after))
                .extracting(TestTargets.Target::about)
                .containsExactly(new AboutDTO("42", "REVIEWER"), null);
        assertThat(TestTargets.of(null, null)).containsExactly(new TestTargets.Target(null, null));
        assertThat(TestTargets.of(null, null).getFirst().outcome(after)).isNull();
    }

    @Test
    void shouldReadATargetAgainstItsOwnExpectationAndElseAgainstTheWork() {
        var work = expectation(null, null, ResultOutcome.MET);
        var reviewer = expectation(42L, "REVIEWER", ResultOutcome.NOT_MET);
        var own = new TestTargets.Target("30/REVIEWER/42", new AboutDTO("42", "REVIEWER"));
        var other = new TestTargets.Target("30/AUTHOR/43", new AboutDTO("43", "AUTHOR"));

        assertThat(TestTargets.expectation(List.of(work, reviewer), own)).isSameAs(reviewer);
        assertThat(TestTargets.expectation(List.of(work, reviewer), other)).isSameAs(work);
        assertThat(TestTargets.expectation(List.of(reviewer), other)).isNull();
    }
}
