package de.tum.cit.aet.hephaestus.agentruns.usage;

import org.springframework.modulith.NamedInterface;

/**
 * Whose credential paid for a unit of LLM usage, and so which of the two caps it counts against.
 */
@NamedInterface(name = "catalog", propagate = false)
public enum UsageFundingSource {
    INSTANCE,
    WORKSPACE,
    ;

    /** What a paid call waits for when nobody has chosen the budget that pays for it. */
    public String budgetNotChosenMessage() {
        return this == WORKSPACE
                ? "Nobody has chosen a monthly cap for this workspace's own AI provider. A workspace admin chooses "
                        + "an amount or No limit under AI models → Usage and budget."
                : "Nobody has chosen a monthly budget for this workspace's shared AI models. An instance admin "
                        + "chooses an amount or No limit under AI models → Usage and budget.";
    }
}
