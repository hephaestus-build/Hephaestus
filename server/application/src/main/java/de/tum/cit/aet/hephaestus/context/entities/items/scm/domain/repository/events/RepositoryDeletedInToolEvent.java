package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.repository.events;

import org.jspecify.annotations.Nullable;

/**
 * The tool deleted this repository, so the workspace keeps no words of its work, also if it stopped the repository
 * before. Published after the removal of the monitor, in the same transaction.
 *
 * @param connectionId the only connection whose work ends, because each connection hears of the deletion itself; null if
 *     the work of every connection of the workspace ends
 */
public record RepositoryDeletedInToolEvent(
        long workspaceId, @Nullable Long connectionId, long serverId, long nativeId) {
    public RepositoryDeletedInToolEvent(long workspaceId, long serverId, long nativeId) {
        this(workspaceId, null, serverId, nativeId);
    }
}
