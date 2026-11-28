package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** The output that a review's jobs store. It holds the measured candidates, which can quote the reviewed work. */
public interface ReviewJobOutputs {
    /** The reviews among {@code reviewIds} with a job that still stores its output. */
    Set<UUID> reviewsHoldingOutput(long workspaceId, Collection<UUID> reviewIds);

    /**
     * Clears the output of the review's settled jobs. Settlement reads it, so a job that is queued, running or not yet
     * settled keeps it.
     *
     * @return the jobs cleared
     */
    int clearSettled(long workspaceId, UUID reviewId);
}
