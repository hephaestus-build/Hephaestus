package de.tum.cit.aet.hephaestus.reviews.step;

/** The state of one try of a step. */
public enum ReviewStepStatus {
    RUNNING,
    SUCCEEDED,
    FAILED,
    /** The attempt of the try ended first. A later attempt began the step again, or can. */
    INTERRUPTED
}
