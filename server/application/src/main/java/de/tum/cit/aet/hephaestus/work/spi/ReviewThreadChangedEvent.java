package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import org.jspecify.annotations.Nullable;

/**
 * A review thread on a work item was resolved or reopened. Work publishes it in the transaction of the change, once for
 * each workspace that indexes the item.
 *
 * @param threadRef the thread as {@link MirroredThreadStateQuery} names it
 * @param actor the provider id of the account that changed it, or null when the provider's event does not say
 */
public record ReviewThreadChangedEvent(
        long workspaceId,
        long itemId,
        @ContentFree String threadRef,
        boolean resolved,
        @ContentFree @Nullable String actor) {}
