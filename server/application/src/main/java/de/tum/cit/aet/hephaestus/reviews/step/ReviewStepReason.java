package de.tum.cit.aet.hephaestus.reviews.step;

/** Why a step failed. Only the server can report a lost call. */
public enum ReviewStepReason {
    READ_DENIED,
    SOURCE_UNAVAILABLE,
    TIMED_OUT,
    MODEL_FAILED,
    /** The step reached a limit, such as the size of a stored output. */
    LIMIT,
    /** The step returned what the server cannot store. */
    INVALID_OUTPUT,
    PROGRAM_FAILED,
    /** Two claims lost the step, each with a model call that has no measurement. */
    CALL_UNKNOWN
}
