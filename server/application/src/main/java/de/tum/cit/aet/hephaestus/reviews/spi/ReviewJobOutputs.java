package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * What the stopped jobs of the earlier engine store that can quote the reviewed work: their output with the outcome
 * beside it, and the contents of their steps. No engine runs these jobs any more. This goes with their tables.
 */
public interface ReviewJobOutputs {
    /** The reviews among {@code reviewIds} with a job that still stores its output or a step's contents. */
    Set<UUID> reviewsHoldingOutput(long workspaceId, Collection<UUID> reviewIds);

    /**
     * Clears the output of the reviews' jobs and the contents of their steps, also of a job that never settled.
     *
     * @return the outputs and the steps cleared
     */
    int clear(long workspaceId, Collection<UUID> reviewIds);
}
