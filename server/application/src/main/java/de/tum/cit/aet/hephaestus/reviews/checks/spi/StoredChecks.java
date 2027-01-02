package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Which checks are stored, and which problems they saw. It answers with ids only, so a caller learns nothing about a check. */
public interface StoredChecks {
    /**
     * The checks among {@code ids} that a person's erasure would leave as they are. It deletes a check that holds the
     * person's words, and it clears migrated history, whose record names no one.
     */
    Set<UUID> keepingWords(long workspaceId, Collection<UUID> ids);

    /**
     * The IDs of every problem that each of the checks saw, in the order of the check. A check that saw none is
     * absent. A problem has the same ID in each check that saw it.
     */
    Map<UUID, List<UUID>> problemIds(long workspaceId, Collection<UUID> checkIds);
}
