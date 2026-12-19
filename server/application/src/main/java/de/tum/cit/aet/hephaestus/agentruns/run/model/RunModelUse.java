package de.tum.cit.aet.hephaestus.agentruns.run.model;

/** The kind of run a model serves. AI Models maps each to the purpose its assignments name. */
public enum RunModelUse {
    /** A practice review of a pull request, issue or conversation. */
    PRACTICE_REVIEW,
    /** A conversation turn. */
    CONVERSATION
}
