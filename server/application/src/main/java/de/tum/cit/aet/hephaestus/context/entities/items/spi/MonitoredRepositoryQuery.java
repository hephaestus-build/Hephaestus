package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import java.util.Map;

/** Current monitored repositories, keyed by their workspace repository item id.
 * This port keeps monitoring persistence and provider models outside the review product module. */
public interface MonitoredRepositoryQuery {
    /** Stored repository IDs for the current, connected repository items. A grant names the stored ID. */
    Map<ItemRef, Long> repositoryIds(long workspaceId, List<Long> itemIds);

    /** Names the monitor of the connection that Hephaestus uses, if several connections read the repository. */
    Map<Long, MonitoredRepositoryRef> repositories(long workspaceId);

    /** The repository item of each monitor, also of the other connections that read the repository. */
    Map<Long, Long> itemsByMonitor(long workspaceId);
}
