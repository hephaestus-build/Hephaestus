package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * A workspace's two caps and what the ledger says has been spent against each, kept as numbers so the budget alert
 * can tell the call that crossed a cap from the calls after it. The spend counts each open or unmeasured call at its
 * upper bound.
 *
 * <p>A {@code null} budget has no cap. Its matching {@code spent} field is also {@code null}.
 */
public record LlmBudgetHeadroom(
        @Nullable BigDecimal instanceSpentUsd,
        @Nullable BigDecimal instanceBudgetUsd,
        boolean instanceHasUnpricedSpend,
        @Nullable BigDecimal workspaceSpentUsd,
        @Nullable BigDecimal workspaceBudgetUsd,
        boolean workspaceHasUnpricedSpend) {
    public static final LlmBudgetHeadroom UNCAPPED = new LlmBudgetHeadroom(null, null, false, null, null, false);

    /** The verdict on the ledger's spend. */
    public LlmBudgetDecision decide() {
        return new LlmBudgetDecision(
                reason(instanceSpentUsd, instanceBudgetUsd, instanceHasUnpricedSpend),
                reason(workspaceSpentUsd, workspaceBudgetUsd, workspaceHasUnpricedSpend));
    }

    private static LlmBudgetBlockReason reason(
            @Nullable BigDecimal spentUsd, @Nullable BigDecimal budgetUsd, boolean hasUnpricedSpend) {
        if (budgetUsd == null || spentUsd == null) {
            return LlmBudgetBlockReason.NONE;
        }
        if (LlmBudgetService.capReached(spentUsd, budgetUsd)) {
            return LlmBudgetBlockReason.EXHAUSTED;
        }
        return hasUnpricedSpend ? LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED : LlmBudgetBlockReason.NONE;
    }
}
