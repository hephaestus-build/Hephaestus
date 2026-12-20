package de.tum.cit.aet.hephaestus.reviews.agent.job;

import org.springframework.modulith.NamedInterface;

/** The original inputs that an admitted review keeps for its composition. */
@NamedInterface(name = "evidence", propagate = false)
public interface KeptCompositionInputs {
    /** Removes the inputs that this job kept, once no composition can resume from them. */
    void forget(ReviewJob job);
}
