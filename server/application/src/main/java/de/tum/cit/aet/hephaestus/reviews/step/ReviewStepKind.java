package de.tum.cit.aet.hephaestus.reviews.step;

/** What a step does. */
public enum ReviewStepKind {
    /** A workflow inside the program, the parent of its steps. */
    WORKFLOW,
    /** A read of the captured work. */
    READ,
    /** A session of a model. */
    AGENT,
    /** Code of the package that calls no model. */
    CODE
}
