package de.tum.cit.aet.hephaestus.ai.budgets.usage;

import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/**
 * Thrown at an LLM enforcement point when the monthly cap of whoever pays for the call is reached. The
 * message is user-facing — it surfaces verbatim on the conversation channel, which is why the copy names the
 * admin who owns that purse's cap.
 *
 * <p>Deliberately not an HTTP exception: it is caught inside the conversation turn and never unwinds to a
 * controller, so a {@code @ResponseStatus} would suggest a status code no client can observe. An
 * enforcement point on a synchronous request path would need a mapping in its controller's advice.
 */
@NamedInterface(name = "catalog", propagate = false)
public class LlmBudgetExhaustedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public LlmBudgetExhaustedException(UsageFundingSource fundingSource) {
        super(message(fundingSource));
    }

    private LlmBudgetExhaustedException(String message) {
        super(message);
    }

    /** The limit of the organization covers every model, so it names no funding source. */
    public static LlmBudgetExhaustedException ofOrganization() {
        return new LlmBudgetExhaustedException("The monthly AI budget of your organization allows no more work. "
                + "Hephaestus pauses until next month, unless an organization admin raises the budget.");
    }

    private static String message(UsageFundingSource fundingSource) {
        return fundingSource == UsageFundingSource.WORKSPACE
                ? "This workspace has reached its monthly AI cap. Hephaestus pauses until next month, unless a "
                        + "workspace admin raises the cap."
                : "This workspace has reached its monthly AI budget. Hephaestus pauses until next month, unless "
                        + "an organization admin raises the budget.";
    }
}
