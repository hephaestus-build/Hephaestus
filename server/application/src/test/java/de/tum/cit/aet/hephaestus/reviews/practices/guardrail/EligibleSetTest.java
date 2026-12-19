package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.excluded;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.facts;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.mode;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.outcome;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.problem;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class EligibleSetTest extends BaseUnitTest {
    @Test
    void shouldHoldOnlyTheMajorWhenACriticalIsExcludedAndACaptureFailed() {
        var major = problem(Severity.MAJOR, "Untested branch");
        var leftOut = excluded(problem(Severity.CRITICAL, "Secret in the diff"));
        var captureFailure =
                outcome(problem(Severity.MAJOR, "Could not read the diff"), ResultOutcome.COULD_NOT_DETERMINE);

        var set = EligibleSet.of(facts(major, leftOut, captureFailure));

        assertThat(set.problems()).containsExactly(major);
        assertThat(set.required()).containsExactly(major);
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackMode.class,
            names = {"OFF", "ON_REQUEST"})
    void shouldKeepAProblemOutWhenItsDestinationsExcludeTheWork(FeedbackMode off) {
        var kept = mode(problem(Severity.CRITICAL, "Secret in the diff"), off);
        var onWork = problem(Severity.MINOR, "Vague commit message");

        var set = EligibleSet.of(facts(kept, onWork));

        assertThat(set.problems()).containsExactly(onWork);
        assertThat(set.required()).isEmpty();
    }

    @Test
    void shouldKeepAProblemOutWhenItBelongsToAnotherReviewAccountOrVersion() {
        var own = problem(Severity.MAJOR, "Untested branch");
        var otherReview = GuardrailFixtures.of(UUID.randomUUID(), GuardrailFixtures.DEVELOPER, Severity.MAJOR, "A");
        var otherAccount = GuardrailFixtures.of(GuardrailFixtures.REVIEW, 99L, Severity.MAJOR, "B");
        var p = problem(Severity.MAJOR, "C");
        var otherVersion = new ObservedProblem(
                p.problemId(),
                p.resultId(),
                p.reviewId(),
                p.developerId(),
                "0000000",
                p.mode(),
                p.outcome(),
                p.readableOnWork(),
                p.excluded(),
                p.severity(),
                p.label(),
                p.statement());

        var set = EligibleSet.of(facts(own, otherReview, otherAccount, otherVersion));

        assertThat(set.problems()).containsExactly(own);
    }
}
