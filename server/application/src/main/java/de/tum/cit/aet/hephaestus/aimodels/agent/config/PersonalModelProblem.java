package de.tum.cit.aet.hephaestus.aimodels.agent.config;

/** Why a model cannot answer personal conversations now, whatever tier it is assigned to. */
public enum PersonalModelProblem {
    /** The model or its connection is turned off. */
    DISABLED,
    /** It has no current price, or the price leaves out a rate, so nothing bounds what a call costs. */
    PRICE_INCOMPLETE,
    /** Its context window or its output limit is not known, so nothing bounds how large a call gets. */
    LIMITS_UNKNOWN
}
