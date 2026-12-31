package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Map;

/** Current monitored repositories, keyed by their workspace repository item id.
 * This port keeps monitoring persistence and provider models outside the review product module. */
public interface MonitoredRepositoryQuery {
    /** Names the monitor of the connection that Hephaestus uses, if several connections read the repository. */
    Map<Long, MonitoredRepositoryRef> repositories(long workspaceId);

    /** The repository item of each monitor, also of the other connections that read the repository. */
    Map<Long, Long> itemsByMonitor(long workspaceId);
}
