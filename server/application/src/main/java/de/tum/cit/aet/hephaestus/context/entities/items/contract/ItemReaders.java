package de.tum.cit.aet.hephaestus.context.entities.items.contract;

import java.util.Collection;
import java.util.Set;

/** Whether words about one item may stand where others read them. */
public interface ItemReaders {
    /**
     * Those of {@code itemIds} that everyone who can read the item {@code placeItemId} may read too, and that
     * Hephaestus may use now. An item is left out unless that is certain, so a missing item is no statement about its
     * readers.
     */
    Set<Long> readableByEveryReaderOf(long workspaceId, long placeItemId, Collection<Long> itemIds);
}
