package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewBudgetAdapter implements ReviewBudget {
    private final RunModelBudgets budgets;

    @Override
    public boolean canRequest(long workspaceId) {
        // Request admission has no frozen funding source. The budget service checks both purses until it is known.
        return budgets.verdict(workspaceId, null) == LlmBudgetBlockReason.NONE;
    }
}
