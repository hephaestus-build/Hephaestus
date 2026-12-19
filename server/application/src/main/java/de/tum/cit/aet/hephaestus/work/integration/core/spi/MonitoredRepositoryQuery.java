package de.tum.cit.aet.hephaestus.work.integration.core.spi;

import java.util.Map;

/** Current monitored repositories, keyed by their workspace repository item id.
 * This port keeps monitoring persistence and provider models outside the review product module. */
public interface MonitoredRepositoryQuery {
    Map<Long, MonitoredRepositoryRef> repositories(long workspaceId);
}
