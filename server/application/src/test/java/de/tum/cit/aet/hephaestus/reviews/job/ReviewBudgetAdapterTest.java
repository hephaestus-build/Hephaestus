package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ReviewBudgetAdapterTest extends BaseUnitTest {
    private final RunModelRoutes models = mock(RunModelRoutes.class);

    @Test
    void shouldRefuseScansWhenTheirBudgetIsAbsentOrNonpositive() {
        var budgets = mock(RunModelBudgets.class);
        // Both purses permit, so only the scan's own budget can refuse; the guard refuses before it asks them.
        lenient().when(budgets.verdict(8L, null)).thenReturn(LlmBudgetBlockReason.NONE);
        var adapter = new ReviewBudgetAdapter(budgets, models);
        assertThat(adapter.canRequest(8, ReviewKind.SCAN, null)).isFalse();
        assertThat(adapter.canRequest(8, ReviewKind.SCAN, BigDecimal.ZERO)).isFalse();
        assertThat(adapter.canRequest(8, ReviewKind.SCAN, BigDecimal.ONE.negate()))
                .isFalse();
        verifyNoInteractions(budgets);
    }

    @Test
    void shouldAdmitBoundedScansAndItemRequestsWhenBothMonthlyPursesPermit() {
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(8L, null)).thenReturn(LlmBudgetBlockReason.NONE);
        var adapter = new ReviewBudgetAdapter(budgets, models);
        assertThat(adapter.canRequest(8, ReviewKind.SCAN, BigDecimal.ONE)).isTrue();
        assertThat(adapter.canRequest(8, ReviewKind.ITEM, null)).isTrue();
    }

    @Test
    void shouldRefuseRequestsWhenEitherUnknownFundingPurseIsBlocked() {
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(8L, null))
                .thenReturn(
                        new LlmBudgetDecision(LlmBudgetBlockReason.EXHAUSTED, LlmBudgetBlockReason.NONE)
                                .forFunding(null),
                        new LlmBudgetDecision(LlmBudgetBlockReason.NONE, LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED)
                                .forFunding(null));
        var adapter = new ReviewBudgetAdapter(budgets, models);
        assertThat(adapter.canRequest(8, ReviewKind.ITEM, null)).isFalse();
        assertThat(adapter.canRequest(8, ReviewKind.SCAN, BigDecimal.ONE)).isFalse();
    }

    @Test
    void shouldRefuseOnlyScansWhileNobodyHasChosenTheBudgetOfTheTeamModel() {
        var budgets = mock(RunModelBudgets.class);
        var route = new ModelRoute(
                8L,
                3L,
                UsageFundingSource.INSTANCE,
                DataHandlingTier.UNDECLARED,
                new ModelTarget(UsageFundingSource.INSTANCE, 8L, 2L, 1L));
        when(models.route(8L, RunModelUse.PRACTICE_REVIEW, null)).thenReturn(Optional.of(route));
        when(budgets.verdict(8L, null)).thenReturn(LlmBudgetBlockReason.NONE);
        when(budgets.verdict(8L, route)).thenReturn(LlmBudgetBlockReason.NOT_CHOSEN, LlmBudgetBlockReason.NONE);
        var adapter = new ReviewBudgetAdapter(budgets, models);

        assertThat(adapter.canRequest(8, ReviewKind.ITEM, null)).isTrue();
        assertThat(adapter.canRequest(8, ReviewKind.SCAN, BigDecimal.ONE)).isFalse();
        // Someone chose since: the next request passes.
        assertThat(adapter.canRequest(8, ReviewKind.SCAN, BigDecimal.ONE)).isTrue();
    }
}
