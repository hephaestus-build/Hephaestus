package de.tum.cit.aet.hephaestus.platform.privacy.spi;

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

    @FunctionalInterface
    interface WorkspaceVisit {
        void accept(long organization, long workspace);
    }
}
