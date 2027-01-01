package de.tum.cit.aet.hephaestus.context.entities.items.contract;

import java.util.Set;

public interface ReviewedMonitors {
    /** Which of the given monitors the workspace includes in reviews, even before indexing. */
    Set<Long> inScope(long workspaceId, Set<Long> monitorIds);
}
