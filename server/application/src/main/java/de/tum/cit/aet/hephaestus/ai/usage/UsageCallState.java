package de.tum.cit.aet.hephaestus.ai.usage;

/** Whether a model call's ledger row still waits for its end. */
public enum UsageCallState {
    /** Written before the call left; nobody measured or settled it yet. */
    OPEN,
    /** Its deadline passed or its source was deleted first; a late measurement may still replace the settlement. */
    SETTLED,
    /** Measured by the call's end, including an end without reported usage. */
    ENDED,
}
