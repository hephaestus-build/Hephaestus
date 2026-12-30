package de.tum.cit.aet.hephaestus.work.contract;

import java.util.Collection;
import java.util.Set;
import java.util.function.Supplier;

/** Whether one member may open items in their tool now. */
public interface OpenableItems {
    /**
     * Asks the tools of {@code itemIds}, so the caller holds no transaction. An item is left out unless its tool
     * confirms the access: a missing item is unknown, removed, of another workspace, or closed to this member.
     */
    Opening open(long workspaceId, long accountId, Collection<Long> itemIds);

    /**
     * @param items the items that the member may open
     * @param recheck those of {@code items} that still stand, asked again after the caller read its rows
     */
    record Opening(Set<Long> items, Supplier<Set<Long>> recheck) {
        public static final Opening NONE = new Opening(Set.of(), Set::of);

        public Opening {
            items = Set.copyOf(items);
        }
    }
}
