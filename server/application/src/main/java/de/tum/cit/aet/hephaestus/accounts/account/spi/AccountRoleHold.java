package de.tum.cit.aet.hephaestus.accounts.account.spi;

/** Holds an account for an effect that comes after the person's request, when no sign-in tells the role. */
public interface AccountRoleHold {
    enum HeldRole {
        NOT_ACTIVE,
        USER,
        INSTANCE_ADMIN
    }

    /**
     * Share-locks an active account until the caller's transaction ends, so a block, an erasure or a lost instance role
     * waits. An account that is not active stays unlocked: the steps of an erasure hold its row while they wait for
     * others. MANDATORY.
     */
    HeldRole hold(long accountId);

    /** Holds the active organization role for a pending write. */
    boolean holdOrganizationAdmin(long accountId);
}
