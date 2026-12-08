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
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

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

    @Test
    void shouldRefuseARequiredProblemWhenItsLabelShowsOnlyInsideItsStatement() {
        var statementOnly = part(major.statement(), major);

        var refusal = refusal(Guardrails.check(facts(major), copy(statementOnly)));

        assertThat(major.statement()).contains(major.label());
        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    /** Each template hides the label and statement where the sanitizer drops them, so no reader of the copy sees them. */
    @ParameterizedTest
    @MethodSource("hidingTemplates")
    void shouldRefuseARequiredProblemWhenItShowsOnlyWhereTheSanitizerDropsIt(String template) {
        var hidden = part(String.format(template, critical.label() + " " + critical.statement()), critical);

        var refusal = refusal(Guardrails.check(facts(critical, minor), copy(hidden, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
        assertThat(refusal.detail()).isEqualTo(critical.problemId().toString());
    }

    static Stream<String> hidingTemplates() {
        return Stream.of(
                "Nice work overall.\n\n<!-- %s -->",
                "![%s](https://github.com/o/r/chart.png) Looks good.",
                "See [the docs][a].\n\n[a]: https://github.com/o/r \"%s\"",
                "Rename the helper.\n\n[a]: https://github.com/o/r \"%s\"");
    }

    /** Each template strikes the label and statement, which a reader then sees as withdrawn. */
    @ParameterizedTest
    @ValueSource(strings = {"~~%s~~ Never mind.", "Looks good. ~%s~ Fixed already."})
    void shouldRefuseARequiredProblemWhenOnlyStruckTextStatesIt(String template) {
        var struck = part(String.format(template, critical.label() + " " + critical.statement()), critical);

        var refusal = refusal(Guardrails.check(facts(critical, minor), copy(struck, stating(minor))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }

    /**
     * Each template puts the label and statement where a provider would draw a diagram or math. The sanitized copy
     * shows them as code, so the check finds them where the reader does.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "```mermaid\ngraph TD\n%%%% %s\nA[Looks good]-->B[Ship it]\n```",
                "```math\n\\phantom{%s}\n```",
                "Looks good. $`\\phantom{%s}`$"
            })
    void shouldShowARequiredProblemAsCodeWhenTheModelWritesItAsADiagramOrMath(String template) {
        var drawn = part(String.format(template, critical.label() + " " + critical.statement()), critical);

        var verdict = Guardrails.check(facts(critical, minor), copy(drawn, stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
        String shown = ((Guardrails.Verdict.Passed) verdict).parts().getFirst();
        assertThat(shown).doesNotContain("```mermaid", "```math").doesNotContainPattern("(?<!\\\\)\\$");
        assertThat(CopyMarkdown.visible(shown)).contains(critical.label() + " " + critical.statement());
    }

    @Test
    void shouldRefuseWhenTheTextStatesALowerProblemFirstWhateverTheCitationOrder() {
        var minorFirst = part(stating(minor).text() + stating(major).text(), major, minor);

        var refusal = refusal(Guardrails.check(facts(major, minor), copy(minorFirst)));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_FIRST);
    }

    @Test
    void shouldPassWhenTheTextStatesTheRequiredProblemFirstWhateverTheCitationOrder() {
        var majorFirst = part(stating(major).text() + stating(minor).text(), minor, major);

        var verdict = Guardrails.check(facts(major, minor), copy(majorFirst));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    @Test
    void shouldRefuseARequiredProblemWhenOnlyALaterPartStatesIt() {
        var intro = part("Thanks for the change.", major);

        var refusal =
                refusal(Guardrails.check(facts(major), new ComposedCopy(List.of(intro, stating(major)), List.of())));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_VERBATIM);
    }
}
