package de.tum.cit.aet.hephaestus.reviews.practices.guardrail;

import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.copy;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.excluded;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.facts;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.mode;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.problem;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.refusal;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.stating;
import static de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailFixtures.unreadable;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.practices.guardrail.GuardrailRefusal.Reason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class GuardrailsTest extends BaseUnitTest {
    private final ObservedProblem major = problem(Severity.MAJOR, "Untested branch");
    private final ObservedProblem minor = problem(Severity.MINOR, "Vague commit message");

    @Test
    void shouldPassACopyThatStatesTheRequiredProblemFirst() {
        var verdict = Guardrails.check(facts(major, minor), copy(stating(major), stating(minor)));

        assertThat(verdict).isInstanceOf(Guardrails.Verdict.Passed.class);
        assertThat(((Guardrails.Verdict.Passed) verdict).parts()).hasSize(2);
    }

    @Test
    void shouldRefuseACopyWhenItCitesAProblemOutsideTheEligibleSet() {
        var left = excluded(problem(Severity.MINOR, "Left out by the person"));

        var refusal = refusal(Guardrails.check(facts(major, left), copy(stating(major), stating(left))));

        assertThat(refusal.reason()).isEqualTo(Reason.OUTSIDE_ELIGIBLE_SET);
        assertThat(refusal.detail()).isEqualTo(left.problemId().toString());
    }

    @Test
    void shouldRefuseACopyWhenItLacksARequiredProblemFirst() {
        var refusal = refusal(Guardrails.check(facts(major, minor), copy(stating(minor), stating(major))));

        assertThat(refusal.reason()).isEqualTo(Reason.REQUIRED_PROBLEM_NOT_FIRST);
        assertThat(refusal.reason().check()).isEqualTo(GuardrailRefusal.Check.REQUIRED_PROBLEM);
    }

    @Test
    void shouldRefuseACitationWhenTheWorksReadersCannotReadIt() {
        var hidden = unreadable(problem(Severity.MINOR, "Private to the person"));

        var refusal = refusal(Guardrails.check(facts(major, hidden), copy(stating(major), stating(hidden))));
        var unknown = new GuardrailRefusal(
                Reason.OUTSIDE_ELIGIBLE_SET, hidden.problemId().toString());

        assertThat(refusal.reason()).isEqualTo(Reason.NOT_READABLE_ON_WORK);
        // The model learns nothing about a problem it may not see: the text equals that of an unknown problem.
        assertThat(refusal.toModel()).isEqualTo(unknown.toModel());
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {"ITEM_CLOSED", "ITEM_MERGED", "ITEM_STATE_INELIGIBLE", "REPEATS_DELIVERED_NOTE", "NOTHING_NEW"})
    void shouldRefuseACopyWhenMainFindsTheWorkIneligible(FeedbackStopReason stop) {
        var facts = new WorkCopyFacts(
                GuardrailFixtures.REVIEW,
                GuardrailFixtures.DEVELOPER,
                GuardrailFixtures.VERSION,
                stop,
                null,
                List.of(major),
                Map.of(),
                GuardrailFixtures.HOSTS);

        var refusal = refusal(Guardrails.check(facts, copy(stating(major))));

        assertThat(refusal.reason()).isEqualTo(Reason.WORK_INELIGIBLE);
        assertThat(refusal.detail()).isEqualTo(stop.name());
    }

    @Test
    void shouldRefuseACopyWhenEachPracticesModeKeepsItsProblemsOffTheWork() {
        var onRequest = mode(major, FeedbackMode.ON_REQUEST);

        var refusal = refusal(Guardrails.check(facts(onRequest), copy(stating(onRequest))));

        assertThat(refusal.reason()).isEqualTo(Reason.NOTHING_FOR_THE_WORK);
    }

    @Test
    void shouldRefuseAnOutcomeStatementWhenItContradictsTheResult() {
        var statements = List.<ComposedCopy.Statement>of(
                new ComposedCopy.Statement.Outcome(major.resultId(), ResultOutcome.MET));

        var refusal = refusal(Guardrails.check(facts(major), new ComposedCopy(List.of(stating(major)), statements)));

        assertThat(refusal.reason()).isEqualTo(Reason.STATEMENT_CONTRADICTS_FACTS);
    }

    @Test
    void shouldRefuseADeliveryStatementWhenItContradictsTheEarlierCopy() {
        var earlier = UUID.randomUUID();
        var facts = new WorkCopyFacts(
                GuardrailFixtures.REVIEW,
                GuardrailFixtures.DEVELOPER,
                GuardrailFixtures.VERSION,
                null,
                null,
                List.of(major),
                Map.of(earlier, FeedbackCopyState.RETRACTED),
                GuardrailFixtures.HOSTS);
        var posted = new ComposedCopy(
                List.of(stating(major)),
                List.of(new ComposedCopy.Statement.Delivery(earlier, FeedbackCopyState.POSTED)));
        var retracted = new ComposedCopy(
                List.of(stating(major)),
                List.of(new ComposedCopy.Statement.Delivery(earlier, FeedbackCopyState.RETRACTED)));

        assertThat(refusal(Guardrails.check(facts, posted)).reason()).isEqualTo(Reason.STATEMENT_CONTRADICTS_FACTS);
        assertThat(Guardrails.check(facts, retracted)).isInstanceOf(Guardrails.Verdict.Passed.class);
    }

    @Test
    void shouldRefuseACopyWhenThePublicHistoryItWasComposedFromChanged() {
        var facts = new WorkCopyFacts(
                GuardrailFixtures.REVIEW,
                GuardrailFixtures.DEVELOPER,
                GuardrailFixtures.VERSION,
                null,
                FeedbackStopReason.PUBLIC_HISTORY_CHANGED,
                List.of(major),
                Map.of(),
                GuardrailFixtures.HOSTS);

        var refusal = refusal(Guardrails.check(facts, copy(stating(major))));

        assertThat(refusal.reason()).isEqualTo(Reason.PUBLICATION_CHANGED);
        assertThat(refusal.detail()).isEqualTo("PUBLIC_HISTORY_CHANGED");
    }

    @Test
    void shouldRefuseAStatementWhenItNamesAResultOrCopyThatTheRowsDoNotHold() {
        var unknownResult = new ComposedCopy(
                List.of(stating(major)),
                List.of(new ComposedCopy.Statement.Outcome(UUID.randomUUID(), ResultOutcome.NOT_MET)));
        var unknownCopy = new ComposedCopy(
                List.of(stating(major)),
                List.of(new ComposedCopy.Statement.Delivery(UUID.randomUUID(), FeedbackCopyState.POSTED)));

        assertThat(refusal(Guardrails.check(facts(major), unknownResult)).reason())
                .isEqualTo(Reason.STATEMENT_CONTRADICTS_FACTS);
        assertThat(refusal(Guardrails.check(facts(major), unknownCopy)).reason())
                .isEqualTo(Reason.STATEMENT_CONTRADICTS_FACTS);
    }
}
