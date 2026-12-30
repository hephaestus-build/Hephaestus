package de.tum.cit.aet.hephaestus.work.contract;

import java.util.Collection;
import java.util.Set;

/** Who may read about an item: whether words about it may stand where others read them, and whether a Mentor may. */
public interface ItemReaders {
    /**
     * Those of {@code itemIds} that everyone who can read the item {@code placeItemId} may read too, and that
     * Hephaestus may use now. An item is left out unless that is certain, so a missing item is no statement about its
     * readers.
     */
    Set<Long> readableByEveryReaderOf(long workspaceId, long placeItemId, Collection<Long> itemIds);

    /**
     * Those of {@code itemIds} in a repository that a team of the workspace hides from contributions. A Mentor reads
     * nothing about them. A review of the work itself still runs, and its feedback stands on the work.
     */
    Set<Long> hiddenFromContributions(long workspaceId, Collection<Long> itemIds);
}
