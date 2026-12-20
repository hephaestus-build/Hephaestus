package de.tum.cit.aet.hephaestus.reviews.agent.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmBudgetDecision;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ReviewBudgetAdapterTest extends BaseUnitTest {
    @Test
    void shouldRefuseScansWhenTheirBudgetIsAbsentOrNonpositive() {
        var budgets = mock(RunModelBudgets.class);
        // Both purses permit, so only the scan's own budget can refuse; the guard refuses before it asks them.
        lenient().when(budgets.verdict(8L, null)).thenReturn(LlmBudgetBlockReason.NONE);
        var adapter = new ReviewBudgetAdapter(budgets);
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
        var adapter = new ReviewBudgetAdapter(budgets);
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
        var adapter = new ReviewBudgetAdapter(budgets);
        assertThat(adapter.canRequest(8, ReviewKind.ITEM, null)).isFalse();
        assertThat(adapter.canRequest(8, ReviewKind.SCAN, BigDecimal.ONE)).isFalse();
    }
}
