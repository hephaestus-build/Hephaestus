package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;

/** The stored state of a step. A step that an ended attempt left open stays RUNNING until it starts again. */
@ContinuingLifecycle("A place has one row, and a later attempt starts an ended step again.")
public enum ReviewStepStatus implements Lifecycle<ReviewStepStatus> {
    RUNNING,
    SUCCEEDED,
    FAILED;

    @Override
    public boolean canTransitionTo(ReviewStepStatus next) {
        return this == RUNNING ? next != RUNNING : next == RUNNING;
    }
}
