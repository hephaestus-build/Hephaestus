package de.tum.cit.aet.hephaestus.agentruns.practices.spi;

import java.util.UUID;

/** Cancels a review job with its run. Reviews implements this port. */
public interface ReviewJobCancellation {
    /**
     * Cancels the job in the caller's transaction, or in its own without one. Its run ends with it, which settles the
     * calls that are still open. A cancelled job stays cancelled; a job that is gone or ended otherwise is an error.
     */
    void cancel(long workspaceId, UUID jobId);
}
