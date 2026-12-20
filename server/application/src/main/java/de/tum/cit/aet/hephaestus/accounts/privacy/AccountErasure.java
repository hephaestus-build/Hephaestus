package de.tum.cit.aet.hephaestus.accounts.privacy;

import org.springframework.modulith.NamedInterface;

/** Resume the frozen erasure request when the account purge runs. */
@NamedInterface("account-deletion")
public interface AccountErasure {
    void eraseForAccount(long accountId);
}
