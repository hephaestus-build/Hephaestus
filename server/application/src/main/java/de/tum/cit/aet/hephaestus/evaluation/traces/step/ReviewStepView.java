package de.tum.cit.aet.hephaestus.evaluation.traces.step;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import io.swagger.v3.oas.annotations.media.Schema;

/** What a reader learns about the state and the model of a call. */
public final class ReviewStepView {
    private ReviewStepView() {}

    @Schema(name = "ReviewCallState")
    public enum State implements Lifecycle<State> {
        RUNNING,
        SUCCEEDED,
        FAILED,
        STOPPED;

        /** A later attempt asks again for a call that gave no answer. An answer stands. */
        @Override
        public boolean canTransitionTo(State next) {
            return switch (this) {
                case RUNNING -> true;
                case FAILED, STOPPED -> next == RUNNING;
                case SUCCEEDED -> false;
            };
        }
    }

    @Schema(name = "ReviewCallModel")
    public enum Model {
        QUICK,
        STRONG
    }

    @Schema(name = "ReviewCallEffort")
    public enum Effort {
        LOW,
        MEDIUM,
        HIGH
    }

    @Schema(name = "ReviewCallFailureReason")
    public enum FailureReason {
        NOT_CAPTURED,
        NO_ACCESS,
        MODEL_FAILED,
        TIME,
        BUDGET,
        LIMIT,
        WORKFLOW_FAILED,
        PROVIDER_AWAY,
        INTERRUPTED
    }
}
