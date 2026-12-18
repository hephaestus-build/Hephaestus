package de.tum.cit.aet.hephaestus.core.privacy;

import org.springframework.modulith.NamedInterface;

/** Start deletion and revoke all sessions in the transaction that admits the erasure. */
@NamedInterface("account-deletion")
public interface AccountDeletion {
    void softDelete(Long accountId);
}
