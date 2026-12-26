package de.tum.cit.aet.hephaestus.workflows.catalog;

import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudget;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudgets;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Reads the instance's default on every runtime role, as {@link InstanceLlmSettingsService} does, because each role
 * that creates a workspace needs it. An amount wins over the no-limit flag, as it does on a workspace.
 */
@Component
@RequiredArgsConstructor
class NewWorkspaceBudgetsAdapter implements NewWorkspaceBudgets {
    private final InstanceLlmSettingsService settings;

    @Override
    public NewWorkspaceBudget sharedModelBudget() {
        InstanceLlmSettings current = settings.get();
        if (current.getNewWorkspaceMonthlyBudgetUsd() != null) {
            return new NewWorkspaceBudget(current.getNewWorkspaceMonthlyBudgetUsd(), false);
        }
        return current.isNewWorkspaceBudgetUnlimited()
                ? new NewWorkspaceBudget(null, true)
                : NewWorkspaceBudget.NOT_SET;
    }
}
