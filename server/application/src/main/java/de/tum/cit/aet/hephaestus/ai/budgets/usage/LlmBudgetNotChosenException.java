package de.tum.cit.aet.hephaestus.ai.budgets.usage;

import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/**
 * Thrown at an LLM enforcement point when nobody chose the monthly budget of the purse that pays for a paid model. The
 * message names who chooses: an instance admin for the shared models, a workspace admin for the workspace's own
 * provider.
 *
 * <p>User-facing message, and not an HTTP exception, for the reasons on {@link LlmBudgetExhaustedException}.
 */
@NamedInterface(name = "catalog", propagate = false)
public class LlmBudgetNotChosenException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public LlmBudgetNotChosenException(UsageFundingSource fundingSource) {
        super(fundingSource.budgetNotChosenMessage());
    }
}
