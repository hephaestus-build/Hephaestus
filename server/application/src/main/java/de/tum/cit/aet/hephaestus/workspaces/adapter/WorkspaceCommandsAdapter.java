package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewPolicy;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCommands;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class WorkspaceCommandsAdapter implements WorkspaceCommands {
    private final WorkspaceRepository workspaces;
    private final ReviewScopeRepositoryRepository targets;

    @Override
    public PracticeReviewPolicy saveReviewPolicy(long workspaceId, PracticeReviewPolicy policy) {
        var workspace = workspaces.findByIdForUpdate(workspaceId).orElseThrow();
        var settings = workspace.getReviewSettings();
        settings.replaceOverrides(policy);
        settings.incrementConfigVersion();
        workspaces.save(workspace);
        return settings.snapshot();
    }

    @Override
    public void replaceReviewScope(
            long workspaceId, ReviewScopeMode repositories, ReviewScopeMode people, Map<Long, List<String>> requested) {
        var desired = new HashMap<>(requested);
        for (var target : targets.findByWorkspaceId(workspaceId)) {
            var branches = desired.remove(target.getRepositoryMonitorId());
            if (branches == null) targets.delete(target);
            else target.setBaseBranches(branches);
        }
        desired.forEach((id, branches) -> targets.save(new ReviewScopeRepository(workspaceId, id, branches)));
        workspaces.findById(workspaceId).orElseThrow().getReviewSettings().applyRollout(repositories, people);
    }

    @Override
    public void carryReviewScope(long workspaceId, long fromMonitorId, long toMonitorId) {
        var carried = targets.findById(new ReviewScopeRepository.Key(workspaceId, fromMonitorId))
                .orElse(null);
        if (carried == null) return;
        var branches = targets.findById(new ReviewScopeRepository.Key(workspaceId, toMonitorId))
                .map(own -> both(own.getBaseBranches(), carried.getBaseBranches()))
                .orElse(carried.getBaseBranches());
        targets.delete(carried);
        targets.save(new ReviewScopeRepository(workspaceId, toMonitorId, branches));
    }

    /** No base branches means every branch. */
    private static List<String> both(List<String> own, List<String> carried) {
        if (own.isEmpty() || carried.isEmpty()) return List.of();
        var branches = new LinkedHashSet<>(own);
        branches.addAll(carried);
        return List.copyOf(branches);
    }

    // The lock makes the previous choice in the audit entry the one that this choice replaces.
    @Override
    public BudgetChange updateInstanceLlmBudget(String workspaceSlug, Supplier<@Nullable BigDecimal> chosenAmountUsd) {
        var workspace = workspaces
                .findByWorkspaceSlugForUpdate(workspaceSlug)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceSlug));
        var change = new BudgetChange(
                workspace.getId(), workspace.getMonthlyLlmBudgetUsd(), workspace.getMonthlyLlmBudgetUnlimitedOrigin());
        workspace.chooseInstanceLlmBudget(chosenAmountUsd.get());
        workspaces.save(workspace);
        return change;
    }

    @Override
    public BudgetChange updateOwnProviderLlmBudget(long workspaceId, @Nullable BigDecimal monthlyBudgetUsd) {
        var workspace = workspaces
                .findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", Long.toString(workspaceId)));
        var change = new BudgetChange(
                workspace.getId(),
                workspace.getMonthlyByoLlmBudgetUsd(),
                workspace.getMonthlyByoLlmBudgetUnlimitedOrigin());
        workspace.chooseOwnProviderLlmBudget(monthlyBudgetUsd);
        workspaces.save(workspace);
        return change;
    }
}
