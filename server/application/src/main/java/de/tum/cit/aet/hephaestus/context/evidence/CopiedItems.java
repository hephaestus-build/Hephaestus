package de.tum.cit.aet.hephaestus.context.evidence;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** What the stored copies of reviewed work were made from. */
public interface CopiedItems {
    /**
     * The copies that name their sources, with none of these items among them. A copy that is gone, or that lost its
     * sources, is absent: it proves nothing.
     */
    Set<UUID> without(long workspaceId, Set<UUID> copies, Collection<Long> itemIds);
}
