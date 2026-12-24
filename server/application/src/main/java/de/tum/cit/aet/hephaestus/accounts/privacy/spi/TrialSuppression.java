package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.UUID;

/** The processing fence for a read of a practice trial: it also names the trials whose report an erasure clears. */
public interface TrialSuppression extends PersonProcessingSuppression {
    /**
     * Whether an erasure froze the report of this practice trial for clearing, from its admission until it completes.
     * The selection also covers a trial that only quotes the person, after the source of that quote is gone.
     */
    boolean isTrialSuppressed(UUID trialId);
}
