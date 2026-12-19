package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import java.io.Serial;

/** A model was newly chosen for personal conversations that could not answer one. */
public class PersonalModelUnusableException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final PersonalModelProblem problem;

    public PersonalModelUnusableException(PersonalModelProblem problem) {
        super(
                switch (problem) {
                    case DISABLED -> "This model or its connection is turned off. Turn it on first.";
                    case PRICE_INCOMPLETE ->
                        "This model has no complete price. Set every rate, or mark it as free of charge, first.";
                    case LIMITS_UNKNOWN ->
                        "This model has no context window or output limit. Enter both on the model first.";
                });
        this.problem = problem;
    }

    public PersonalModelProblem problem() {
        return problem;
    }
}
