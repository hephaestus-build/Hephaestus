package de.tum.cit.aet.hephaestus.reviews.agent.job;

import java.time.Instant;
import org.springframework.modulith.NamedInterface;

/** Removes work-place handoffs whose copy deadline or inputs expired. */
@NamedInterface(name = "jobs", propagate = false)
public interface HandoffExpiry {
    /**
     * Deletes up to {@code batchSize} handoffs that expired before {@code now}, oldest first.
     *
     * @return the number of deleted handoffs
     */
    int deleteExpired(Instant now, int batchSize);
}
