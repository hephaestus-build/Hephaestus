package de.tum.cit.aet.hephaestus.platform.privacy;

/** Resume the frozen erasure request when the account purge runs. */
public interface AccountErasure {
    void eraseForAccount(long accountId);

    /** Erases what the modules keep for the account outside the account's own rows, in the caller's transaction. */
    void eraseReferences(long accountId);
}
