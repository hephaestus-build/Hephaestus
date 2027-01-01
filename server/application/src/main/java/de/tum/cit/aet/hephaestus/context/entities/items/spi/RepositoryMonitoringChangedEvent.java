package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;

/**
 * The repositories that a workspace monitors changed: a monitor binds, gets the ID of another repository, or is removed.
 * Work reconciles the items, and a running Hephaestus turn of the workspace ends.
 * Published synchronously inside the monitor transaction, after its changes are flushed.
 * The repository ids identify exact source rows, including rows whose last monitor was removed.
 *
 * <p>{@code retainIndex} marks a GitLab Stop. The workspace keeps the repository item and the work indexed under it,
 * although the source is no longer monitored. Any other change unindexes a source that the workspace no longer
 * monitors.
 */
public record RepositoryMonitoringChangedEvent(
        long workspaceId, long connectionId, List<Long> repositoryIds, boolean retainIndex) {
    public RepositoryMonitoringChangedEvent {
        repositoryIds = List.copyOf(repositoryIds);
    }

    public RepositoryMonitoringChangedEvent(long workspaceId, long connectionId, List<Long> repositoryIds) {
        this(workspaceId, connectionId, repositoryIds, false);
    }
}
