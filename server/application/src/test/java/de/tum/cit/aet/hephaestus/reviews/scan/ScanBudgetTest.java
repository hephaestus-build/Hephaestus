package de.tum.cit.aet.hephaestus.reviews.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewSpend;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetDecision;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExecutionSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.node.JsonNodeFactory;

class ScanBudgetTest extends BaseUnitTest {
    private final RunModelUsage modelUsage = mock(RunModelUsage.class);
    private final ReviewMemberAiPolicy policy = mock(ReviewMemberAiPolicy.class);
    private final RunModelStarts admission = mock(RunModelStarts.class);
    private final RunModelBudgets monthly = mock(RunModelBudgets.class);
    private final ReviewMethodVerifier methods = mock(ReviewMethodVerifier.class);
    private final ScanBudget budget = new ScanBudget(
            methods,
            new GatewayLimits(4194304, 120, 1000),
            modelUsage,
            policy,
            admission,
            monthly,
            new PracticeReviewProperties(5, null, 12, 16000, 342_000, Duration.ofMinutes(10)));
    private final ReviewAssignmentSnapshot assignment = RuntimeReviewTestData.assignment(null, null);
    private final ScanExecutionSnapshot scan = scanFor(assignment);

    private static ScanExecutionSnapshot scanFor(ReviewAssignmentSnapshot selected) {
        return new ScanExecutionSnapshot(
                RuntimeReviewTestData.review(ReviewKind.SCAN, selected),
                ReviewStatus.RUNNING,
                BigDecimal.TEN,
                Instant.now(),
                false,
                false,
                true,
                true,
                Set.of(selected.id().practiceId()),
                2,
                0,
                0,
                0);
    }

    private ReviewAssignmentSnapshot program() {
        var practice = assignment.practice();
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(
                        assignment.id().reviewId(), 41, assignment.id().itemId()),
                assignment.item(),
                assignment.version(),
                null,
                "program",
                new PinnedPractice(
                        41,
                        42,
                        practice.definition(),
                        practice.reviewDigest(),
                        new ReviewMethod(1, "c".repeat(64), List.of()),
                        practice.level()));
    }

    @Test
    void shouldCheckPermissionWithoutPricingOrRoutingPrograms() {
        var program = program();
        var state = scanFor(program);
        var selected = List.of(program);
        when(policy.permitsSharedWork(1L, state.review().id())).thenReturn(true);
        when(policy.permitsAi(1L, state.review().id(), selected)).thenReturn(true);
        assertThat(budget.permits(state, selected)).isTrue();
        verify(policy).suppressedAssignment(1L, state.review().id(), selected);
        verify(policy, never()).route(any(Long.class), any(), any());
        verifyNoInteractions(methods, modelUsage, admission, monthly);
    }

    @ParameterizedTest
    @CsvSource({
        "true, false, , AUTHORITY_CHANGED",
        "true, true, PERSON_DATA_ERASED, AUTHORITY_CHANGED",
        "true, true, PERSON_ATTRIBUTION_UNKNOWN, PERSON_ATTRIBUTION_UNKNOWN",
        "false, true, , BOARD_REVIEWS_OFF"
    })
    void shouldRefuseProgramsForTheRecordedReason(
            boolean team, boolean permitsAi, @Nullable ReviewJobCancellationReason cause, ReviewStopReason expected) {
        var program = program();
        var state = scanFor(program);
        var selected = List.of(program);
        var id = state.review().id();
        when(policy.permitsSharedWork(1L, id)).thenReturn(team);
        if (team) when(policy.suppressedAssignment(1L, id, selected)).thenReturn(cause);
        // Earlier refusals short-circuit this check. A permitted choice must not mask a restricted source.
        lenient().when(policy.permitsAi(1L, id, selected)).thenReturn(permitsAi);
        var refusal = assertThatThrownBy(() -> budget.permits(state, selected));
        if (expected == ReviewStopReason.PERSON_ATTRIBUTION_UNKNOWN)
            refusal.isInstanceOf(ScanAttributionUnknownException.class)
                    .hasCauseInstanceOf(ReviewMemberAiPolicy.SourceAttributionUnknown.class);
        else
            refusal.isInstanceOfSatisfying(
                    ScanBudget.PermissionLost.class,
                    denied -> assertThat(denied.reason).isEqualTo(expected));
        verifyNoInteractions(methods, modelUsage, admission, monthly);
    }

    @Test
    void shouldStopAMixedScanWhenTheRouteDisappearsBeforeAProgramFile() {
        var program = program();
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        when(policy.route(1L, scan.review().id(), List.of(program.id()))).thenReturn(Optional.empty());
        assertThatThrownBy(() -> budget.permits(scan, List.of(program)))
                .isInstanceOf(ScanModelUnavailableException.class);
    }

    @Test
    void shouldPriceOnlyTheModelPracticeOfAMixedFile() {
        var program = program();
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(new BigDecimal("9.97"), true));
        admitPricedModel(
                LlmBudgetDecision.ALLOWED, UsageFundingSource.INSTANCE, List.of(program.id(), assignment.id()));
        assertThat(budget.permits(scan, List.of(program, assignment))).isTrue();
        verify(admission).cost(any(), eq(12000L), eq(12000L));
    }

    private void admitPricedModel(LlmBudgetDecision monthlyDecision) {
        admitPricedModel(monthlyDecision, UsageFundingSource.INSTANCE);
    }

    /** One file of one practice, 1,000 tokens each way at one dollar per million, priced by AI Models. */
    private void admitPricedModel(LlmBudgetDecision monthlyDecision, UsageFundingSource funding) {
        admitPricedModel(monthlyDecision, funding, List.of(assignment.id()));
    }

    private void admitPricedModel(
            LlmBudgetDecision monthlyDecision, UsageFundingSource funding, List<ReviewAssignmentId> ids) {
        var target = new ModelTarget(funding, 1L, 2L, 1L);
        var route = new ModelRoute(1L, 3L, funding, DataHandlingTier.UNDECLARED, target);
        var price = JsonNodeFactory.instance.objectNode().put("price", "frozen");
        when(policy.route(1L, scan.review().id(), ids)).thenReturn(Optional.of(route));
        when(admission.admit(route))
                .thenReturn(new AdmittedRunModel(
                        LlmApiProtocol.OPENAI_COMPLETIONS.wire(),
                        "https://models.example",
                        "model",
                        1000,
                        1000,
                        null,
                        target,
                        funding,
                        price,
                        600));
        when(admission.cost(eq(price), any(Long.class), any(Long.class)))
                .thenAnswer(
                        call -> Optional.of(BigDecimal.valueOf((long) call.getArgument(1) + (long) call.getArgument(2))
                                .movePointLeft(6)));
        when(monthly.verdict(eq(1L), any()))
                .thenAnswer(call -> monthlyDecision.forFunding(
                        call.getArgument(1, ModelRoute.class).funding()));
    }

    @Test
    void shouldPermitTheNextFileWhenAnEarlierZeroCallFailureLeftNoSpend() {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        admitPricedModel(LlmBudgetDecision.ALLOWED);
        assertThat(budget.permits(scan, List.of(assignment))).isTrue();
    }

    @Test
    void shouldReportUnverifiableUsageWhenAnEarlierRealCallHasNoPrice() {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, false));
        assertThatThrownBy(() -> budget.permits(scan, List.of(assignment)))
                .isInstanceOf(ScanUsageUnverifiableException.class)
                .hasMessageContaining("earlier scan model calls");
    }

    @Test
    void shouldKeepBudgetExhaustionWhenPricedSpendExceedsTheScanCap() {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(new BigDecimal("11"), true));
        admitPricedModel(LlmBudgetDecision.ALLOWED);
        assertThat(budget.permits(scan, List.of(assignment))).isFalse();
    }

    @Test
    void shouldReportUnverifiableUsageWhenTheMonthlyGateCannotPriceEarlierCalls() {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        admitPricedModel(new LlmBudgetDecision(LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED, LlmBudgetBlockReason.NONE));
        assertThatThrownBy(() -> budget.permits(scan, List.of(assignment)))
                .isInstanceOf(ScanUsageUnverifiableException.class)
                .hasMessageContaining("earlier workspace model calls");
    }

    @Test
    void shouldKeepBudgetExhaustionWhenThePricedMonthlyCapIsReached() {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        admitPricedModel(new LlmBudgetDecision(LlmBudgetBlockReason.EXHAUSTED, LlmBudgetBlockReason.NONE));
        assertThat(budget.permits(scan, List.of(assignment))).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"INSTANCE, An instance admin", "WORKSPACE, A workspace admin"})
    void shouldNameWhoChoosesWhenAnUnchosenMonthlyBudgetHoldsAScan(UsageFundingSource funding, String chooser) {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        admitPricedModel(
                new LlmBudgetDecision(LlmBudgetBlockReason.NOT_CHOSEN, LlmBudgetBlockReason.NOT_CHOSEN), funding);

        assertThatThrownBy(() -> budget.permits(scan, List.of(assignment)))
                .isInstanceOf(ScanBudgetNotChosenException.class)
                .hasMessageContainingAll("Nobody has chosen", chooser);
        verify(admission, never()).cost(any(), any(Long.class), any(Long.class));
    }

    @Test
    void shouldCarryAnUnattributedSourceToTheScanWithItsOwnCause() {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        var unattributed = new ReviewMemberAiPolicy.SourceAttributionUnknown();
        when(policy.route(1L, scan.review().id(), List.of(assignment.id()))).thenThrow(unattributed);

        assertThatThrownBy(() -> budget.permits(scan, List.of(assignment)))
                .isInstanceOf(ScanAttributionUnknownException.class)
                .hasCause(unattributed);
    }

    @ParameterizedTest
    @EnumSource(
            value = UsageFundingSource.class,
            names = {"INSTANCE", "WORKSPACE"})
    void shouldJudgeOnlyTheMonthlyCapOfThePurseThatAdmissionPriced(UsageFundingSource funding) {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        var instanceExhausted = new LlmBudgetDecision(LlmBudgetBlockReason.EXHAUSTED, LlmBudgetBlockReason.NONE);
        var workspaceExhausted = new LlmBudgetDecision(LlmBudgetBlockReason.NONE, LlmBudgetBlockReason.EXHAUSTED);
        boolean instance = funding == UsageFundingSource.INSTANCE;

        admitPricedModel(instance ? workspaceExhausted : instanceExhausted, funding);
        assertThat(budget.permits(scan, List.of(assignment))).isTrue();

        admitPricedModel(instance ? instanceExhausted : workspaceExhausted, funding);
        assertThat(budget.permits(scan, List.of(assignment))).isFalse();
    }

    @Test
    void shouldRefuseAnUnpricedModelBeforeItReservesAnything() {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        admitPricedModel(LlmBudgetDecision.ALLOWED);
        when(admission.cost(any(), any(Long.class), any(Long.class))).thenReturn(Optional.empty());
        assertThatThrownBy(() -> budget.permits(scan, List.of(assignment)))
                .isInstanceOf(ScanModelUnavailableException.class)
                .hasMessage("A scan cannot reserve an unpriced model");
    }

    @Test
    void shouldRefuseAChangedPinnedModelBeforeItAdmitsOrCostsAnything() {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        admitPricedModel(LlmBudgetDecision.ALLOWED);
        var changed = new ReviewJobStateConflictException(
                "The configured model or judgment options changed after the review was pinned");
        doThrow(changed).when(methods).requireReviewModel(eq(List.of(assignment)), any());

        assertThatThrownBy(() -> budget.permits(scan, List.of(assignment))).isSameAs(changed);
        verify(admission, never()).admit(any());
        verify(admission, never()).cost(any(), any(Long.class), any(Long.class));
    }
}
