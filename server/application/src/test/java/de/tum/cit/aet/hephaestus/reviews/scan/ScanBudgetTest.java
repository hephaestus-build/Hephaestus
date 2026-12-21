package de.tum.cit.aet.hephaestus.reviews.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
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
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExecutionSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
            new PracticeReviewProperties(false, 15, 5, null, 12, 16000, 342_000, Duration.ofMinutes(10)));
    private final ReviewAssignmentSnapshot assignment = RuntimeReviewTestData.assignment(null, null);
    private final ScanExecutionSnapshot scan = new ScanExecutionSnapshot(
            RuntimeReviewTestData.review(ReviewKind.SCAN, assignment),
            ReviewStatus.RUNNING,
            BigDecimal.TEN,
            Instant.now(),
            false,
            true,
            true,
            Set.of(31L),
            2,
            0,
            0,
            0);

    private void admitPricedModel(LlmBudgetDecision monthlyDecision) {
        admitPricedModel(monthlyDecision, UsageFundingSource.INSTANCE);
    }

    /** One file of one practice, 1,000 tokens each way at one dollar per million, priced by AI Models. */
    private void admitPricedModel(LlmBudgetDecision monthlyDecision, UsageFundingSource funding) {
        var target = new ModelTarget(funding, 1L, 2L, 1L);
        var route = new ModelRoute(1L, 3L, funding, DataHandlingTier.UNDECLARED, target);
        var price = JsonNodeFactory.instance.objectNode().put("price", "frozen");
        when(policy.route(1L, scan.review().id(), List.of(assignment.id()))).thenReturn(Optional.of(route));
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
    void shouldNameWhoChoosesWhenTheMonthlyBudgetStopsAScan(UsageFundingSource funding, String chooser) {
        when(modelUsage.reviewSpend(1L, scan.review().id())).thenReturn(new ReviewSpend(BigDecimal.ZERO, true));
        admitPricedModel(
                new LlmBudgetDecision(LlmBudgetBlockReason.NOT_CHOSEN, LlmBudgetBlockReason.NOT_CHOSEN), funding);

        try (var logs = new LogCapture(ScanBudget.class)) {
            assertThat(budget.permits(scan, List.of(assignment))).isFalse();
            assertThat(logs.messagesAtLeast(Level.INFO))
                    .anySatisfy(message -> assertThat(message)
                            .contains(
                                    "Nobody has chosen",
                                    chooser,
                                    "reviewId=" + scan.review().id()));
        }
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
        doThrow(changed).when(methods).require(eq(assignment.practice().method()), eq("review"), any());

        assertThatThrownBy(() -> budget.permits(scan, List.of(assignment))).isSameAs(changed);
        verify(admission, never()).admit(any());
        verify(admission, never()).cost(any(), any(Long.class), any(Long.class));
    }
}
