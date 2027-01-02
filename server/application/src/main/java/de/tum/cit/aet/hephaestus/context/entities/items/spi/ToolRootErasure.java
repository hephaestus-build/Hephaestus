package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Erases what one source-control tool stores above its repositories: organizations with their teams, or groups. Each
 * tool has one bean. It deletes only what no workspace holds any more, and does nothing for the root of another tool.
 *
 * <p>Both steps join the transaction of the erasure, which holds the row of the workspace.
 */
public interface ToolRootErasure {
    /**
     * Reads what hangs on the roots, before the erasure removes the monitors and the repositories.
     *
     * @param connectionId the connection that ends, or null when the whole workspace is purged
     * @param releasedRoots the roots whose link the erasure released, also those of another tool
     * @param repositoryIds the repositories that lose their use in the workspace
     */
    Step begin(
            long workspaceId,
            @Nullable Long connectionId,
            Collection<Long> releasedRoots,
            Collection<Long> repositoryIds);

    /** The second step, after the erasure deleted the unused repositories. */
    interface Step {
        /**
         * Deletes the roots that nobody holds, and what the workspace set for a team or group that it reaches no more.
         *
         * @param remainingRepositoryIds the repositories that the workspace still uses
         * @return the number of deleted teams or groups
         */
        int finish(List<Long> remainingRepositoryIds);
    }
}
