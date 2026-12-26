package de.tum.cit.aet.hephaestus.workflows.usage;

/** Whether a workspace's purse holds a call's upper bound ({@link LlmBudgetService#hold}). */
public enum LlmBudgetHold {
    /** The bound fits under the cap of the purse that pays for the call, or that purse has no cap. */
    FITS,
    /** The bound fits once the workspace's open calls end: their bounds free up as they are measured. */
    HELD_BY_OPEN_CALLS,
    /** A call of the month has neither a price nor a bound, so nobody can say what is left under the cap. */
    UNVERIFIABLE,
    /** The cap is reached, or the bound does not fit even once every open call has ended. */
    EXHAUSTED,
    /** The call has no upper bound, so no capped purse can hold it. */
    UNBOUNDED,
    /** Nobody chose the budget of the purse that pays, and the call is paid. */
    NOT_CHOSEN
}
