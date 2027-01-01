package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** The part of {@link ToolRepositories} that removes monitors and names the stored repositories that lose a use. */
interface ToolRepositoryRemovals {
    /** How many monitors of every workspace read the stored repository, also under a path that a move left. */
    long countForRepository(long repositoryId);

    /** The stored repositories that the monitor reads. */
    List<Long> repositoryIds(long monitorId);

    /** The stored repositories that lose a use when the monitor goes, also under a path that a move left. */
    List<Long> removalRepositoryIds(long monitorId);

    /**
     * The stored repositories that lose a use when the monitors of this connection go, or all monitors of the workspace
     * for null.
     */
    List<Long> removalRepositoryIds(long workspaceId, @Nullable Long connectionId);

    void remove(long workspaceId, long monitorId);

    /**
     * Claims the stored repository for its deletion, and answers false if this tool stores none with this id. The claim
     * keeps new uses out until the transaction ends. It never waits, because the caller already holds removed items that
     * a running event can need: a refused claim throws and rolls the whole removal back.
     */
    boolean claimForDeletion(long repositoryId);

    /**
     * Delete the claimed row in bulk so the database cascades to its work. Ending a review can leave that work
     * managed. An entity removal would make Hibernate reject its reference to the removed parent before the cascade.
     */
    void delete(long repositoryId);

    /** Removes the monitors of this connection, or of the whole workspace for null. */
    void clear(long workspaceId, @Nullable Long connectionId);
}
