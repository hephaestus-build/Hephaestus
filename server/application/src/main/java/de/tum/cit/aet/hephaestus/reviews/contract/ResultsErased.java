package de.tum.cit.aet.hephaestus.reviews.contract;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Reviews erased results of these items, or quotes in them, because the source was withdrawn. It is published in the transaction of the
 * erasure. A reader that kept words of these results outside the database has to end them.
 *
 * @param since when the first of these results was recorded. No earlier word can repeat one
 */
public record ResultsErased(UUID id, long workspaceId, Set<Long> items, Instant since) {
    public ResultsErased {
        items = Set.copyOf(items);
    }
}
