package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentService;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService.MeasuredSpend;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "overview", propagate = false)
public class OverviewModels {
    private final RunModelRoutes routes;
    private final ModelAssignmentService assignments;
    private final LlmBudgetService budgets;

    public OverviewModelState models(WorkspaceContext workspace, boolean includeDetails) {
        long id = workspace.id();
        var review = routes.route(id, RunModelUse.PRACTICE_REVIEW, null)
                .filter(route -> route.tier().isWithin(DataHandlingTier.CLOUD));
        var chat = routes.route(id, RunModelUse.CONVERSATION, null)
                .filter(route -> route.tier().isWithin(DataHandlingTier.CLOUD));
        var reviewBudget = review.map(route -> budgets.verdict(id, route)).orElse(LlmBudgetBlockReason.NONE);
        var chatBudget = chat.map(route -> budgets.verdict(id, route)).orElse(LlmBudgetBlockReason.NONE);
        var bindings = assignments.getBindings(workspace);
        var unavailable = bindings.stream()
                .filter(binding -> binding.isEnabled() && !assignments.isReady(binding))
                .map(binding -> binding.getPurpose())
                .toList();
        return new OverviewModelState(
                review.isPresent(),
                chat.isPresent(),
                reviewBudget == LlmBudgetBlockReason.NOT_CHOSEN,
                reviewBudget == LlmBudgetBlockReason.EXHAUSTED || chatBudget == LlmBudgetBlockReason.EXHAUSTED,
                reviewBudget == LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED
                        || chatBudget == LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED,
                unavailable.contains(ModelPurpose.PRACTICE_REVIEW),
                unavailable.contains(ModelPurpose.CONVERSATION),
                includeDetails && review.isPresent()
                        ? bindings.stream()
                                .filter(binding ->
                                        binding.getId().equals(review.get().assignmentId()))
                                .findFirst()
                                .map(binding -> binding.getWorkspaceModel() == null
                                        ? Objects.requireNonNull(binding.getInstanceModel())
                                                .getDisplayName()
                                        : binding.getWorkspaceModel().getDisplayName())
                                .orElse(null)
                        : null,
                includeDetails && review.isPresent()
                        ? review.get().funding() == UsageFundingSource.WORKSPACE
                                ? budgets.measuredWorkspaceSpend(id)
                                : budgets.measuredInstanceSpend(id)
                        : null);
    }

    @NamedInterface(name = "overview", propagate = false)
    public record OverviewModelState(
            boolean reviewReady,
            boolean chatReady,
            boolean reviewNeedsBudget,
            boolean budgetReached,
            boolean unpricedUsage,
            boolean reviewUnavailable,
            boolean chatUnavailable,
            @Nullable String reviewModel,
            @Nullable MeasuredSpend budget) {}
}
