package de.tum.cit.aet.hephaestus.workflows.usage;

import de.tum.cit.aet.hephaestus.workflows.catalog.InstanceLlmSettings;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        description = "The shared-model budget that a new workspace starts with. It applies only to workspaces created"
                + " after it is set; each existing workspace keeps its own budget.")
public record NewWorkspaceBudgetDTO(
        @Nullable @Schema(description = "The monthly amount in USD; null when choice is not LIMIT")
        BigDecimal monthlyBudgetUsd,

        @NonNull
        @Schema(
                description = "LIMIT: a new workspace starts with this amount. NO_LIMIT: it starts with no limit, as"
                        + " a person's choice. NOT_CHOSEN: no default is set, so nobody has chosen the budget of a"
                        + " new workspace yet. Never NO_LIMIT_NOT_CHOSEN_BY_PERSON.")
        LlmBudgetChoice choice) {

    /** An amount wins over the no-limit flag, as it does on a workspace. */
    static NewWorkspaceBudgetDTO from(InstanceLlmSettings settings) {
        BigDecimal amount = settings.getNewWorkspaceMonthlyBudgetUsd();
        if (amount != null) return new NewWorkspaceBudgetDTO(amount, LlmBudgetChoice.LIMIT);
        return new NewWorkspaceBudgetDTO(
                null, settings.isNewWorkspaceBudgetUnlimited() ? LlmBudgetChoice.NO_LIMIT : LlmBudgetChoice.NOT_CHOSEN);
    }
}
