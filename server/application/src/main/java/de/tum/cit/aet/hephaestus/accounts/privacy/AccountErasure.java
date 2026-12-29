package de.tum.cit.aet.hephaestus.accounts.privacy;

import org.springframework.modulith.NamedInterface;

/** Resume the frozen erasure request when the account purge runs. */
@NamedInterface("account-deletion")
public interface AccountErasure {
    void eraseForAccount(long accountId);

    /** Erases what the modules keep for the account outside the account's own rows, in the caller's transaction. */
    void eraseReferences(long accountId);
}
