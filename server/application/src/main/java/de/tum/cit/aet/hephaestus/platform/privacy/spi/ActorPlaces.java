package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.Collection;
import java.util.function.LongConsumer;

/**
 * Visits each organization where an account of the bound organization can have acted. That is every organization for an
 * account of the first one: an instance admin acts in all of them, and can since have lost that role. It is the own
 * organization for every other account.
 *
 * <p>A visit binds its place and no person, so a table that needs a workspace refuses a query of
 * {@link #inOrganizations}. The binding of the caller returns after the last visit. Each operation needs a transaction.
 * Write the pending changes of the entities before the visits and at the end of each one.
 */
public interface ActorPlaces {
    /** @param visit takes the id of the organization */
    void inOrganizations(LongConsumer visit);

    /** Visits each workspace of these organizations. */
    void inWorkspaces(WorkspaceVisit visit);

    /**
     * Visits each workspace of the bound organization, and no other organization: for rows that name a person by an
     * identity, a name or a text.
     *
     * @param visit takes the id of the workspace
     */
    void inOwnWorkspaces(LongConsumer visit);

    /** Visits these workspaces of the bound organization, in the given order. */
    void inOwnWorkspaces(Collection<Long> workspaces, LongConsumer visit);

    /**
     * Visits the rows of the bound organization that have no workspace. A table that also holds rows of workspaces shows
     * only these rows, and every other table of workspaces refuses a query.
     */
    void inNoWorkspace(Runnable visit);

    @FunctionalInterface
    interface WorkspaceVisit {
        void accept(long organization, long workspace);
    }
}
