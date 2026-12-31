package de.tum.cit.aet.hephaestus.reviews.contract;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Reviews erased results of one item, because their source was withdrawn. It is published in the transaction of the
 * erasure. A reader that kept words of these results outside the database has to end them.
 *
 * @param people the accounts that the results are about
 * @param since when the first of these results was recorded, so no earlier word can repeat one
 */
public record ResultsErased(UUID id, long workspaceId, long itemId, Set<Long> people, Instant since) {
    public ResultsErased {
        people = Set.copyOf(people);
    }
}
