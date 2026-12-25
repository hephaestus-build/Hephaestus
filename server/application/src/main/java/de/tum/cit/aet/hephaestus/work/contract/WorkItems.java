package de.tum.cit.aet.hephaestus.work.contract;

import java.util.Map;
import java.util.Set;

public interface WorkItems {
    /**
     * The kind of each requested item in this workspace, including removed items for historical records.
     * Unknown ids and ids of other workspaces have no entry.
     */
    Map<Long, String> kinds(long workspaceId, Set<Long> itemIds);
}
