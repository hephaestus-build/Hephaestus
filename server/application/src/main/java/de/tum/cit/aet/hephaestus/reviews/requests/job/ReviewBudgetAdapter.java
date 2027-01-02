package de.tum.cit.aet.hephaestus.reviews.requests.job;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.ai.budgets.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewBudget;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewBudgetAdapter implements ReviewBudget {
    private final RunModelBudgets budgets;

    @Override
    public boolean canRequest(long workspaceId) {
        // The funding source is unknown until selection. Check both budgets before admission.
        return budgets.verdict(workspaceId, null) == LlmBudgetBlockReason.NONE;
    }
}
