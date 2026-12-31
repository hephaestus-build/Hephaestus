package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.UUID;

/**
 * Clears what the sightings and the quotes of migrated results hold of a person's words. Nothing records whose words
 * those are, so an erasure clears all of them. The database refuses it for the sighting of a later result.
 */
public interface MigratedProofText {
    /**
     * A sighting keeps its problem, whether the result saw it, its place and its severity. A quote keeps its row, with its
     * source kind, its revision and its digests. The caller holds the lock on the results and its transaction.
     */
    void clear(long workspaceId, Collection<UUID> resultIds);
}
