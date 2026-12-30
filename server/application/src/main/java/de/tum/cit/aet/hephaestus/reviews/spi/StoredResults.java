package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Which results are stored, and which problems they saw. It answers with ids only, so a caller learns nothing about an observation. */
public interface StoredResults {
    /**
     * The results among {@code ids} that a person's erasure would leave as they are. It deletes a result that holds the
     * person's words, and it clears migrated history, whose record names no one.
     */
    Set<UUID> keepingWords(long workspaceId, Collection<UUID> ids);

    /**
     * The IDs of every problem that each of the results saw, in the order of the result. A result that saw none is
     * absent. A problem has the same ID in each result that saw it.
     */
    Map<UUID, List<UUID>> problemIds(long workspaceId, Collection<UUID> resultIds);
}
