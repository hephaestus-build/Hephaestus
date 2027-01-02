package de.tum.cit.aet.hephaestus.reviews.requests.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetDecision;
import de.tum.cit.aet.hephaestus.ai.budgets.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class ReviewBudgetAdapterTest extends BaseUnitTest {
    @Test
    void shouldAcceptARequestWhenBothBudgetsAreAvailable() {
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(8L, null)).thenReturn(LlmBudgetBlockReason.NONE);
        assertThat(new ReviewBudgetAdapter(budgets).canRequest(8)).isTrue();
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
