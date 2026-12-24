package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewBudgetAdapter implements ReviewBudget {
    private final RunModelBudgets budgets;
    private final RunModelRoutes models;

    @Override
    public boolean canRequest(long workspaceId, ReviewKind kind, @Nullable BigDecimal budgetUsd) {
        if (kind == ReviewKind.SCAN && (budgetUsd == null || budgetUsd.signum() <= 0)) return false;
        // Request admission has no frozen funding source. The budget service checks both purses until it is known.
        if (budgets.verdict(workspaceId, null) != LlmBudgetBlockReason.NONE) return false;
        return kind != ReviewKind.SCAN || scanBudgetChosen(workspaceId);
    }

    // An item review waits in the queue for the choice. A scan has a deadline, so a batch must not start one after the
    // other while nobody has chosen the budget of the model that serves team work.
    private boolean scanBudgetChosen(long workspaceId) {
        return models.route(workspaceId, RunModelUse.PRACTICE_REVIEW, null)
                .map(route -> budgets.verdict(workspaceId, route) == LlmBudgetBlockReason.NONE)
                .orElse(true);
    }
}
