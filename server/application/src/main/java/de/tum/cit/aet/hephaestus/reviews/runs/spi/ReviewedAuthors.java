package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import java.util.Set;

/** Whose work the reviews of an item read. */
public interface ReviewedAuthors {
    /** The authors whom a review of this item recorded. Requires a transaction that is bound to the workspace. */
    Set<Long> of(long workspaceId, long itemId);
}
