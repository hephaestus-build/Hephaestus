package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Removes again, after a database restore, what a workspace dropped of a repository after the recovery point, as the
 * erasure recovery manifest lists it. Recovery can restore a project stop even when the backup lacks the repository.
 *
 * <p>{@code copiesErasedThrough} is the end of the looks that the removal by an admin ended in conversations. With it,
 * recovery also erases again what Hephaestus made from the work. Without it, the removal erased none of that.
 */
public interface RestoredRepositoryRemovals {

    /** Takes the monitor off the workspace's list, and unindexes the repositories that no monitor reads now. */
    void removeMonitorAgain(long workspaceId, long monitorId, @Nullable Instant copiesErasedThrough);

    /** Removes the workspace's kept work of the repository: its index items and its Activity. */
    void removeKeptWorkAgain(long workspaceId, long repositoryId);

    /**
     * Stops the GitLab project in the workspace, as the operator did, and removes the work that the stop kept. The stop
     * receipt that the live removal spent is not needed: the receipt only guards a live request. The project comes from
     * the fact's native ID or the restored repository. The fact or the restored repository item can identify the
     * connection even after a disconnect. Otherwise, exactly one GitLab connection must match and it must be active.
     *
     * @return false if the stop cannot be restored and the workspace has no work or monitor to protect
     * @throws IllegalStateException if the references conflict or an unresolved stop could expose restored work
     */
    boolean removeStoppedProjectAgain(
            long workspaceId,
            long repositoryId,
            long itemId,
            @Nullable Long nativeId,
            @Nullable Long connectionId,
            @Nullable Instant copiesErasedThrough);
}
