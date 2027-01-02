package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Collection;
import java.util.Set;

/** Which items an event started a review of, for a module that does not own reviews. */
public interface StartedReviews {
    /** Those of these items of the workspace. */
    Set<Long> startedByEvent(long workspaceId, Collection<Long> itemIds);
}
