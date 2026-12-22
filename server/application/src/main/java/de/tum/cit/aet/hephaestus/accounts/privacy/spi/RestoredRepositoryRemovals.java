package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Removes again, after a database restore, what a workspace dropped of a repository after the recovery point, as the
 * erasure recovery manifest lists it. A repository, a monitor or kept work that the restore lacks changes nothing. No
 * step checks the connection state or a stop receipt: the live removal checked them once, and the restore must hold what
 * the live installation held.
 */
public interface RestoredRepositoryRemovals {

    /** Takes the monitor off the workspace's list, and unindexes the repositories that no monitor reads now. */
    void removeMonitorAgain(long workspaceId, long monitorId);

    /** Removes the workspace's kept work of the repository: its index items and its Activity. */
    void removeKeptWorkAgain(long workspaceId, long repositoryId);

    /**
     * Stops the GitLab project in the workspace, as the operator did, and removes the work that the stop kept. The stop
     * receipt that the live removal spent is not needed: the receipt only guards a live request. The project comes from
     * the fact's native ID, or, for a fact of an earlier release, from the restored repository row. Its server comes from
     * the fact's connection, which a later disconnect can have ended, or, for a fact of an earlier release, from the
     * active connection. The kept work goes also when the project cannot be stopped.
     *
     * @param nativeId the project's native ID that the fact names, or {@code null} for a fact of an earlier release
     * @param connectionId the GitLab connection that the project was stopped on, or {@code null} for a fact of an earlier
     *     release
     * @param receipt the stop receipt that the original removal named; it is the fact's entry ID
     * @return whether the project is stopped; {@code false} when neither the fact nor the restore names the project or its
     *     server
     */
    boolean removeStoppedProjectAgain(
            long workspaceId, long repositoryId, @Nullable Long nativeId, @Nullable Long connectionId, UUID receipt);
}
