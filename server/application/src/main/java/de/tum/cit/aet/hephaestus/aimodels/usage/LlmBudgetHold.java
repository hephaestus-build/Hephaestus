package de.tum.cit.aet.hephaestus.aimodels.usage;

/**
 * Whether a workspace's purse holds a call's upper bound ({@link LlmBudgetService#hold}). Declared from the mildest to
 * the most final verdict: a call that two purses judge takes the later one.
 */
public enum LlmBudgetHold {
    /** The bound fits under every cap that pays for the call, or no cap applies. */
    FITS,
    /** The bound fits once the workspace's open calls end: their bounds free up as they are measured. */
    HELD_BY_OPEN_CALLS,
    /** A call of the month has neither a price nor a bound, so nobody can say what is left under the cap. */
    UNVERIFIABLE,
    /** The cap is reached, or the bound does not fit even once every open call has ended. */
    EXHAUSTED,
    /** The call has no upper bound, so no capped purse can hold it. */
    UNBOUNDED;

    /** The more final of two verdicts. */
    LlmBudgetHold or(LlmBudgetHold other) {
        return compareTo(other) >= 0 ? this : other;
    }
}
