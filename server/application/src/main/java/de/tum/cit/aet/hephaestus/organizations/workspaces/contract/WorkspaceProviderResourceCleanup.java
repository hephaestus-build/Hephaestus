package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

import java.util.function.BooleanSupplier;

/**
 * Removes what a workspace's connections created at their providers, such as webhooks, before the purge erases the
 * credentials that a removal needs.
 */
public interface WorkspaceProviderResourceCleanup {
    /**
     * Runs with no transaction open, before the purge. A removal that does not finish stays recorded for an
     * instance admin; only a failure to disconnect propagates, and then the purge does not start.
     *
     * <p>Asks {@code stillRemoving} before each connection and stops when it answers false. An owner can cancel
     * a scheduled erasure while a provider answers.
     */
    void removeBeforePurge(long workspaceId, BooleanSupplier stillRemoving);
}
