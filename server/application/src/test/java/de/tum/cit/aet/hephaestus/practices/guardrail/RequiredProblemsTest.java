package de.tum.cit.aet.hephaestus.practices.guardrail;

import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.copy;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.excluded;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.facts;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.part;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.problem;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.refusal;
import static de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailFixtures.stating;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.guardrail.GuardrailRefusal.Reason;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class RequiredProblemsTest extends BaseUnitTest {
    private final ObservedProblem critical = problem(Severity.CRITICAL, "Secret in the diff");
    private final ObservedProblem major = problem(Severity.MAJOR, "Untested branch");
    private final ObservedProblem minor = problem(Severity.MINOR, "Vague commit message");

    @Test
    void shouldRefuseACopyWhenItLeavesOutAMajorProblem() {
        var refusal = refusal(Guardrails.check(facts(critical, major, minor), copy(stating(critical), stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_MISSING);
        assertThat(refusal.detail()).isEqualTo(major.problemId().toString());
    }

    @Test
    void shouldPassWhenLabelsAndStatementsAppearVerbatimBeforeAnyMinorProblem() {
        var summary = stating(critical, major);

        var verdict = Guardrails.check(facts(minor, major, critical), copy(summary, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
        var text = ((Guardrails.Verdict.Passed) verdict).parts().getFirst();
        assertThat(text).contains(critical.label(), critical.statement(), major.label(), major.statement());
    }

    @Test
    void shouldRefuseARequiredProblemWhenItsLabelIsReworded() {
        var reworded = part("**A branch without a test**\n\n" + major.statement(), major);

        var refusal = refusal(Guardrails.check(facts(major, minor), copy(reworded, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    @Test
    void shouldRefuseARequiredProblemWhenItsStatementIsMissing() {
        var labelOnly = part("**" + major.label() + "**", major);

        var refusal = refusal(Guardrails.check(facts(major), copy(labelOnly)));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    @Test
    void shouldNotRequireAMajorProblemWhenAConfirmedExclusionLeftItOut() {
        var left = excluded(major);

        var verdict = Guardrails.check(facts(left, minor), copy(stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }
}
