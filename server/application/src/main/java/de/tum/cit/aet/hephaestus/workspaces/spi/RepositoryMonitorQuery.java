package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.List;

/** Facts of monitors that need no monitor row. */
public interface RepositoryMonitorQuery {
    /** Monitor identities across workspaces; callers lock and recheck an exclusion before withdrawal. */
    List<MonitorRef> findByNameIgnoringCase(String nameWithOwner);

    /** The workspace's monitored repositories that the provider has not reported as missing. */
    List<MonitoredRepository> available(long workspaceId);

    /** {@code nativeId} is the provider's own ID. It stays when the repository moves, and its old name can name another. */
    record MonitoredRepository(String nameWithOwner, long nativeId) {}

    record MonitorRef(long workspaceId, long monitorId) {}
}
