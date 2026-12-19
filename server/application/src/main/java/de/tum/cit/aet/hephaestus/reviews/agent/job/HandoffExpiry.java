package de.tum.cit.aet.hephaestus.reviews.agent.job;

import java.time.Instant;

/** Removes work-place handoffs whose copy deadline or inputs expired. */
public interface HandoffExpiry {
    /**
     * Deletes up to {@code batchSize} handoffs that expired before {@code now}, oldest first.
     *
     * @return the number of deleted handoffs
     */
    int deleteExpired(Instant now, int batchSize);
}
