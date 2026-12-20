package de.tum.cit.aet.hephaestus.accounts.privacy;

import org.springframework.modulith.NamedInterface;

/**
 * Start deletion and revoke all sessions in the transaction that admits the erasure. Accounts owns the account row and
 * its tokens. Privacy calls this port and does not write them itself.
 */
@NamedInterface("account-deletion")
public interface AccountDeletion {
    void softDelete(Long accountId);

    /**
     * An administrator's erasure: marks the account {@code DELETING} at the transaction time unless it is deleted, and
     * revokes every issued token. The caller holds the account lock.
     */
    void startErasure(long accountId);

    /**
     * A direct purge or a restored erasure: marks the account {@code DELETING} unless it is deleting or deleted, keeps an
     * earlier deletion time, and revokes every issued token only when the account changed.
     */
    void startErasureOnce(long accountId);
}
