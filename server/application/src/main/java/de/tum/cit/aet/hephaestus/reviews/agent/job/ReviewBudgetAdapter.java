package de.tum.cit.aet.hephaestus.reviews.agent.job;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewBudgetAdapter implements ReviewBudget {
    private final RunModelBudgets budgets;

    @Override
    public boolean canRequest(long workspaceId, ReviewKind kind, @Nullable BigDecimal budgetUsd) {
        if (kind == ReviewKind.SCAN && (budgetUsd == null || budgetUsd.signum() <= 0)) return false;
        // Request admission has no frozen funding source. The budget service checks both purses until it is known.
        return budgets.verdict(workspaceId, null) == LlmBudgetBlockReason.NONE;
    }
}
