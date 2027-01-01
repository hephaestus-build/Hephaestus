package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.UUID;

/**
 * Clears what the findings and the quotes of migrated checks hold of a person's words. Nothing records whose words
 * those are, so an erasure clears all of them. The database refuses it for the finding of a later check.
 */
public interface MigratedProofText {
    /**
     * A finding keeps its problem, whether the check saw it, its place and its severity. A quote keeps its row, with its
     * source kind, its revision and its digests. The caller holds the lock on the checks and its transaction.
     */
    void clear(long workspaceId, Collection<UUID> checkIds);
}
