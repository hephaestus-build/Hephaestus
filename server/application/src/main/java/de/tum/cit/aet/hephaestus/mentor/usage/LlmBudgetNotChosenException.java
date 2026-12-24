package de.tum.cit.aet.hephaestus.mentor.usage;

import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import java.io.Serial;

/**
 * Thrown at an LLM enforcement point when nobody chose the monthly budget of the purse that pays for a paid model. The
 * message names who chooses: an instance admin for the shared models, a workspace admin for the workspace's own
 * provider.
 *
 * <p>User-facing message, and not an HTTP exception, for the reasons on {@link LlmBudgetExhaustedException}.
 */
public class LlmBudgetNotChosenException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public LlmBudgetNotChosenException(UsageFundingSource fundingSource) {
        super(fundingSource.budgetNotChosenMessage());
    }
}
