package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.function.BooleanSupplier;

/**
 * Removes what a workspace's connections created at their providers, such as webhooks, before the purge erases the
 * credentials that a removal needs.
 */
public interface WorkspaceProviderResourceCleanup {
    /**
     * Runs with no transaction open, before the purge. A removal that does not finish stays recorded for an
     * instance admin; only a failure to disconnect propagates, and then the purge does not start.
     */
    default void removeBeforePurge(long workspaceId) {
        removeBeforePurge(workspaceId, () -> true);
    }

    /**
     * As {@link #removeBeforePurge(long)}, but it asks {@code stillRemoving} before each connection, with no transaction
     * open, and stops once it answers false. A caller that can lose its reason to remove, such as a workspace that a new
     * installation reopens meanwhile, keeps the connections it has not reached yet.
     */
    void removeBeforePurge(long workspaceId, BooleanSupplier stillRemoving);
}
