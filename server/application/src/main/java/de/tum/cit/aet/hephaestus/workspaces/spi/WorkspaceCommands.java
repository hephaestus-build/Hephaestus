package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewPolicy;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Mutations join the caller's workspace transaction and retain its workspace row lock. */
public interface WorkspaceCommands {
    void markPracticeCatalogInstalled(long workspaceId, Instant installedAt);

    PracticeReviewPolicy saveReviewPolicy(long workspaceId, PracticeReviewPolicy policy, boolean rolloutChanged);

    void replaceReviewScope(
            long workspaceId, ReviewScopeMode repositories, ReviewScopeMode people, Map<Long, List<String>> targets);

    void patchGeneratedPaths(long workspaceId, Map<Long, List<String>> paths);

    /** Resolve and lock the team workspace before checking the choice. A null result means no limit. */
    BudgetChange updateInstanceLlmBudget(String workspaceSlug, Supplier<@Nullable BigDecimal> chosenAmountUsd);

    /** {@link #updateInstanceLlmBudget} for the budget of the workspace's own provider. */
    BudgetChange updateOwnProviderLlmBudget(long workspaceId, @Nullable BigDecimal monthlyBudgetUsd);

    /**
     * The budget before the change: an amount, or no limit with who chose it, or neither when nobody had chosen.
     */
    record BudgetChange(
            long workspaceId,
            @Nullable BigDecimal previousLimit,
            @Nullable LlmBudgetOrigin previousUnlimitedOrigin) {}
}
