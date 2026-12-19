package de.tum.cit.aet.hephaestus.reviews.agent.job;

/** The original inputs that an admitted review keeps for its composition. */
public interface KeptCompositionInputs {
    /** Removes the inputs that this job kept, once no composition can resume from them. */
    void forget(ReviewJob job);
}
