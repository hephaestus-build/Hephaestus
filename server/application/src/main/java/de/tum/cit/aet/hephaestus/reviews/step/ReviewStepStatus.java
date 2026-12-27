package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;

/** The state of one try of a step. */
public enum ReviewStepStatus implements Lifecycle<ReviewStepStatus> {
    RUNNING,
    SUCCEEDED,
    FAILED,
    /** The attempt of the try ended first. A later attempt began the step again, or can. */
    INTERRUPTED;

    @Override
    public boolean canTransitionTo(ReviewStepStatus next) {
        return this == RUNNING && next != RUNNING;
    }
}
