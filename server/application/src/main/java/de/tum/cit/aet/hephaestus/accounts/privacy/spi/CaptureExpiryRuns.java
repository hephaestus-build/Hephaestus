package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/**
 * Takes the result of each run that deletes the captured work past its expiry date, so that its alert covers the run.
 */
public interface CaptureExpiryRuns {

    /**
     * @param deleted the versions that the run deleted
     * @param complete false when due versions may remain for the next run
     */
    void captureExpiryEnded(long deleted, boolean complete);

    /** @param deleted the versions that the run deleted before it failed */
    void captureExpiryFailed(long deleted);
}
