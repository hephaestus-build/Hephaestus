package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/**
 * A {@link PersonDataContributor} whose erasure locks workspace rows. Every writer locks a workspace row before an
 * account row (see {@code ProviderSyncLocks} for the whole order), and an erasure step locks the person's and the
 * administrator's account rows. So the step takes this store's workspace rows first, in the transaction of its own
 * step and before the account rows (#6803).
 */
public interface HoldsWorkspaceRows {
    /**
     * Locks, in id order, the workspace rows that the store's erasure of {@code selection} locks, in the same mode.
     * The erasure takes them again later, which waits for nothing.
     */
    void holdWorkspaceRows(PersonDataSelection selection, PersonScope frozenScope);
}
