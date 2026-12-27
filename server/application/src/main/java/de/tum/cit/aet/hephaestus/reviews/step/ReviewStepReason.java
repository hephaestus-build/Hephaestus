package de.tum.cit.aet.hephaestus.reviews.step;

/** Why a step failed, in the words of the program: {@code review-steps.ts} names the same codes. */
public enum ReviewStepReason {
    READ_DENIED,
    SOURCE_UNAVAILABLE,
    TIMED_OUT,
    MODEL_FAILED,
    /** The step reached a limit, such as the size of a stored output. */
    LIMIT,
    /** The step returned what the server cannot store. */
    INVALID_OUTPUT,
    PROGRAM_FAILED
}
