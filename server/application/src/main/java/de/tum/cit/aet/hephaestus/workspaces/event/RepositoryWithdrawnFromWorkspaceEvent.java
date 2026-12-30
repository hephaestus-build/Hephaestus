package de.tum.cit.aet.hephaestus.workspaces.event;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A workspace loses what it holds of these exact source repositories, not only the monitor. Stopping a monitor keeps a
 * workspace's history, so this is a separate event. Published inside the withdrawal transaction, while the source rows
 * still exist: {@code activity_event.repository_id} is set to null when its repository goes.
 */
public record RepositoryWithdrawnFromWorkspaceEvent(
        long workspaceId, @Nullable Long connectionId, List<Long> repositoryIds) {
    /** An instance exclusion applies to all imports of these exact provider repositories. */
    public RepositoryWithdrawnFromWorkspaceEvent(long workspaceId, List<Long> repositoryIds) {
        this(workspaceId, null, repositoryIds);
    }

    public RepositoryWithdrawnFromWorkspaceEvent {
        repositoryIds = List.copyOf(repositoryIds);
    }
}
