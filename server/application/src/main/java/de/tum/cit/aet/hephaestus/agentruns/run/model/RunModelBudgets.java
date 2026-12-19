package de.tum.cit.aet.hephaestus.agentruns.run.model;

import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import org.jspecify.annotations.Nullable;

/** Whether a workspace's caps still let a run spend. AI Models keeps the caps and the month's spend. */
public interface RunModelBudgets {
    /**
     * Why the cap of {@code funding} refuses more spend, or {@link LlmBudgetBlockReason#NONE}. A run whose purse is
     * not known yet is judged by both caps.
     */
    LlmBudgetBlockReason verdict(long workspaceId, @Nullable UsageFundingSource funding);
}
