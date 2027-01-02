package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import org.jspecify.annotations.Nullable;

/**
 * Removes again, after a database restore, what a workspace dropped of a repository after the recovery point, as the
 * erasure recovery manifest lists it. Recovery can restore a project stop even when the backup lacks the repository.
 */
public interface RestoredRepositoryRemovals {

    /** Takes the monitor off the workspace's list, and unindexes the repositories that no monitor reads now. */
    void removeMonitorAgain(long workspaceId, long monitorId);

    /**
     * Stops the GitLab project in the workspace, as the operator did, and removes the work that the stop kept. The stop
     * receipt that the live removal spent is not needed: the receipt only guards a live request. The connection can have
     * ended.
     *
     * @param nativeId null if the fact comes from its log event; the restored repository then names the project
     * @return false if the stop cannot be restored and the workspace has no work or monitor to protect
     * @throws IllegalStateException if the references conflict or an unresolved stop could expose restored work
     */
    boolean removeStoppedProjectAgain(
            long workspaceId, long repositoryId, long itemId, @Nullable Long nativeId, long connectionId);
}
