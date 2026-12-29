package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetDecision;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class ReviewBudgetAdapterTest extends BaseUnitTest {
    @Test
    void shouldAdmitItemRequestsWhenBothMonthlyPursesPermit() {
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(8L, null)).thenReturn(LlmBudgetBlockReason.NONE);
        var adapter = new ReviewBudgetAdapter(budgets);
        assertThat(adapter.canRequest(8)).isTrue();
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
        assertThat(adapter.canRequest(8)).isFalse();
        assertThat(adapter.canRequest(8)).isFalse();
    }
}
