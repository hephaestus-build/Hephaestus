package de.tum.cit.aet.hephaestus.workflows.usage;

import de.tum.cit.aet.hephaestus.workspaces.spi.LlmBudgetOrigin;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** What a monthly budget of a workspace is: a limit, no limit, or no choice yet. */
@Schema(
        description = "What a monthly budget is. LIMIT: the monthly amount is the limit, and zero pauses paid calls."
                + " NO_LIMIT: a person chose no limit. NO_LIMIT_NOT_CHOSEN_BY_PERSON: the upgrade kept the no limit"
                + " that an empty budget meant before, and an admin should choose. NOT_CHOSEN: nobody chose yet.")
public enum LlmBudgetChoice {
    NOT_CHOSEN,
    LIMIT,
    NO_LIMIT,
    NO_LIMIT_NOT_CHOSEN_BY_PERSON;

    /** A person's choice: the amount as the limit, or no limit when {@code amountUsd} is null. */
    public static LlmBudgetChoice chosen(@Nullable BigDecimal amountUsd) {
        return amountUsd == null ? NO_LIMIT : LIMIT;
    }

    /** The choice that a budget's amount and the origin of its no limit record. */
    public static LlmBudgetChoice of(@Nullable BigDecimal amountUsd, @Nullable LlmBudgetOrigin unlimitedOrigin) {
        if (amountUsd != null) return LIMIT;
        if (unlimitedOrigin == null) return NOT_CHOSEN;
        return switch (unlimitedOrigin) {
            case ADMIN -> NO_LIMIT;
            case UPGRADE -> NO_LIMIT_NOT_CHOSEN_BY_PERSON;
        };
    }
}
