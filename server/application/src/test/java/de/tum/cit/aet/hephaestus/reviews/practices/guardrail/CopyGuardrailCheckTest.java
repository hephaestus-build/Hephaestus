package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.copy;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.facts;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.problem;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.refusal;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.stating;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailRefusal.Reason;
import de.tum.cit.aet.hephaestus.reviews.practices.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.Constructor;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** The contract of the guardrails as the composer calls them. */
class CopyGuardrailCheckTest extends BaseUnitTest {
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final CopyGuardrailCheck guardrails = new CopyGuardrailCheck(meters);

    @Test
    void shouldReturnTheRefusalReasonAndWriteNoCopyStateWhenACheckRefuses() {
        var major = problem(Severity.MAJOR, "Untested branch");
        var minor = problem(Severity.MINOR, "Vague commit message");
        var facts = facts(major, minor);
        var copy = copy(stating(minor));
        var factsBefore = facts.toString();
        var copyBefore = copy.toString();

        var refusal = refusal(guardrails.check(facts, copy));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_MISSING);
        assertThat(refusal.toModel()).contains(major.problemId().toString());
        assertThat(facts.toString()).isEqualTo(factsBefore);
        assertThat(copy.toString()).isEqualTo(copyBefore);
        // Its one dependency is the meter registry: it reaches no repository, so it cannot write a copy.
        assertThat(Arrays.stream(CopyGuardrailCheck.class.getConstructors()).map(Constructor::getParameterTypes))
                .singleElement()
                .satisfies(types -> assertThat(types).containsExactly(MeterRegistry.class));
        assertThat(count("required_problem")).isEqualTo(1.0);
        assertThat(count("passed")).isZero();
    }

    @Test
    void shouldRegisterEveryOutcomeAtStart() {
        assertThat(meters.find(PracticeMetrics.COPY_GUARDRAIL_CHECKS).counters())
                .extracting(counter -> counter.getId().getTag("outcome"))
                .containsExactlyInAnyOrder("passed", "destination", "reference", "required_problem", "markdown");
    }

    private double count(String outcome) {
        return meters.get(PracticeMetrics.COPY_GUARDRAIL_CHECKS)
                .tag("outcome", outcome)
                .counter()
                .count();
    }
}
