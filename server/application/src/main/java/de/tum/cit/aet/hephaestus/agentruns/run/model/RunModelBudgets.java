package de.tum.cit.aet.hephaestus.agentruns.run.model;

import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Whether a workspace's budgets still let a run spend. AI Models keeps the budgets and the month's spend. */
public interface RunModelBudgets {
    /**
     * Why the budget of the purse that pays for {@code route} refuses more spend, or {@link LlmBudgetBlockReason#NONE}.
     * A purse that nobody chose refuses a paid model, never a free one. A run whose route is not known yet is judged by
     * both caps, and an unchosen purse does not refuse it: its model, and so its price, is not known.
     */
    LlmBudgetBlockReason verdict(long workspaceId, @Nullable ModelRoute route);
    /** An estimate for planning, in tokens priced at the frozen model's highest rate. The gateway holds the money. */
    @Nullable
    Long planningTokens(long workspaceId, JsonNode model);
}
