package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/**
 * Records the runs of a privacy job that another module owns, on the shared privacy-job meters. The account module owns
 * the meters, so each job's name and outcome stay one of a fixed set.
 */
public interface PrivacyJobRuns {
    /**
     * One run of the job that deletes the old messages of the mentor's places ended.
     *
     * @param complete whether the run deleted every message that was due; a run that spent its budget left some
     * @param deleted the messages that the run deleted
     */
    void mentorMessagesExpired(boolean complete, long deleted);

    /** One run of the job that deletes the old messages of the mentor's places failed. */
    void mentorMessageExpiryFailed();
}
