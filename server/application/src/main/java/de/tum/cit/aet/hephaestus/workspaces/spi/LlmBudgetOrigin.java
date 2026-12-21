package de.tum.cit.aet.hephaestus.workspaces.spi;

/**
 * Who chose that a monthly LLM budget of a workspace has no limit. A budget with an amount needs no origin: the amount
 * is the choice. A budget with neither has no choice yet.
 */
public enum LlmBudgetOrigin {
    /** A person chose no limit: an instance admin for the shared-model budget, a workspace admin for its provider. */
    ADMIN,
    /** The upgrade kept the no limit that an empty budget meant before. Nobody chose it. */
    UPGRADE
}
