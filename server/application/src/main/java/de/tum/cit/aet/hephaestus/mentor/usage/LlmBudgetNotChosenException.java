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
        super(message(fundingSource));
    }

    private static String message(UsageFundingSource fundingSource) {
        return fundingSource == UsageFundingSource.WORKSPACE
                ? "This workspace has no monthly cap for its own AI provider yet. A workspace admin chooses an amount "
                        + "or No limit under AI usage."
                : "This workspace has no monthly AI budget yet. An instance admin chooses an amount or No limit "
                        + "under AI usage.";
    }
}
