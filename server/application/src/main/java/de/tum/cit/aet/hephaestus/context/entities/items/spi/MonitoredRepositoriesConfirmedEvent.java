package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;

/**
 * The workspace still monitors the same repositories, at the same or at a new path. Work brings their items up to date.
 * Published synchronously inside the monitor transaction, after its changes are flushed.
 *
 * <p>Every sync publishes it. It changes nothing that an agent may read, so a running Hephaestus turn goes on. A change
 * of the monitored repositories is a {@link RepositoryMonitoringChangedEvent}.
 */
public record MonitoredRepositoriesConfirmedEvent(long workspaceId, long connectionId, List<Long> repositoryIds) {
    public MonitoredRepositoriesConfirmedEvent {
        repositoryIds = List.copyOf(repositoryIds);
    }
}
