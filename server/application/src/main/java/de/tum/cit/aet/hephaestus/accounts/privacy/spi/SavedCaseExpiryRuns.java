package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/** Takes the result of each run that deletes the saved cases whose time or access ended, so that its alert covers the run. */
public interface SavedCaseExpiryRuns {

    /**
     * @param deleted the cases that the run deleted
     * @param complete false when the run could not handle each case
     */
    void savedCaseExpiryEnded(long deleted, boolean complete);

    /** @param deleted the cases that the run deleted before it failed */
    void savedCaseExpiryFailed(long deleted);
}
