package de.tum.cit.aet.hephaestus.accounts.account.spi;

public interface AccountAbsorptionContributor {
    /**
     * Prepare owner-specific constraints before any person rows move. The claim holds the unclaimed account's keys and
     * no account row yet, so a contributor locks here the rows that come before account rows, such as workspaces.
     */
    default void beforeAbsorb(long claimedAccountId, long unclaimedAccountId) {}

    void absorb(long claimedAccountId, long unclaimedAccountId);

    /** Validate owner-specific constraints after all person rows move and before cleanup. */
    default void afterAbsorb(long claimedAccountId, long unclaimedAccountId) {}

    /**
     * The person of an unclaimed account signed in for the first time. The account keeps its id and is active from now
     * on. The claim holds the account's keys and its row.
     */
    default void claimedInPlace(long accountId) {}

    default void finish(long claimedAccountId, long unclaimedAccountId) {}
}
