package de.tum.cit.aet.hephaestus.ai.budgets;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * The body for both monthly budgets. Which purse a request governs is carried by the path it is sent to, so the field
 * name does not encode it a second time.
 */
@Schema(
        description = "Choose a monthly LLM budget: send exactly one of a monthly amount, or unlimited: true for no"
                + " limit. Both together, or neither, answers 422 budget-choice-required and changes nothing.")
public record UpdateLlmBudgetRequestDTO(
        @Nullable
        @DecimalMin(value = "0.00")
        @Digits(integer = 8, fraction = 2)
        @Schema(
                description = "Limit in USD; 0 pauses the affected work immediately. Leave it out when unlimited is"
                        + " true. The purse it governs is the one the path names, and only that one:"
                        + " /admin/workspaces/{workspaceSlug}/llm/budget limits spend on shared (instance) models,"
                        + " /workspaces/{workspaceSlug}/llm/budget limits the workspace's spend on its own connected"
                        + " provider, and /admin/llm/new-workspace-budget sets the shared-model budget that each new"
                        + " workspace starts with. The two purses are never added together.")
        BigDecimal monthlyBudgetUsd,

        @Nullable
        @Schema(
                description = "true chooses no limit, and then monthlyBudgetUsd must be absent. false or absent"
                        + " needs an amount.")
        Boolean unlimited) {

    /**
     * The amount that the request chooses, or {@code null} when it chooses no limit.
     *
     * @throws BudgetChoiceRequiredException when the request has neither an amount nor {@code unlimited: true}, or both
     */
    @Nullable
    public BigDecimal chosenAmountUsd() {
        boolean noLimit = Boolean.TRUE.equals(unlimited);
        if (noLimit == (monthlyBudgetUsd != null)) throw new BudgetChoiceRequiredException();
        return monthlyBudgetUsd;
    }
}
