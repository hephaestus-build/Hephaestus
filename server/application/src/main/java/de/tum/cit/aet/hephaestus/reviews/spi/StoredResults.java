package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Which results are still stored. It answers with ids only, so a caller learns nothing about an observation. */
public interface StoredResults {
    /**
     * The results among {@code ids} that a person's erasure would leave as they are. It deletes a result that holds the
     * person's words, and it clears migrated history, whose record names no one.
     */
    Set<UUID> keepingWords(long workspaceId, Collection<UUID> ids);
}
