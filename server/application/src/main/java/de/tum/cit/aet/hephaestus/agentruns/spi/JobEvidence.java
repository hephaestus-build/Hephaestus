package de.tum.cit.aet.hephaestus.agentruns.spi;

import java.util.Set;
import java.util.UUID;

/**
 * The server-owned evidence copies of review jobs, which go before the rows of their jobs. An implementation awaits the
 * deletion of every attempt, including failed attempts, and prevents a running attempt from recreating evidence. A failed
 * acknowledgement stops the erasure.
 */
public interface JobEvidence {
    void eraseJobEvidence(Set<UUID> jobIds);
}
