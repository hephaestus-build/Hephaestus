package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * What a review's jobs store that can quote the reviewed work: their output, which holds the measured candidates, with
 * the outcome and the measurement's end beside it, and the copy of the work that they keep for a composition.
 */
public interface ReviewJobOutputs {
    /** The reviews among {@code reviewIds} with a job that still stores its output or a copy of the work. */
    Set<UUID> reviewsHoldingOutput(long workspaceId, Collection<UUID> reviewIds);

    /**
     * Clears the output of the reviews' settled jobs and deletes their copy of the work. A job that is not settled can
     * still read them, so it keeps them. A settled job that is queued or running again, to compose, loses them.
     *
     * @return the outputs cleared plus the copies deleted
     */
    int clearSettled(long workspaceId, Collection<UUID> reviewIds);
}
