package de.tum.cit.aet.hephaestus.core.privacy;

import org.springframework.modulith.NamedInterface;

/** Revoke all issued tokens in the transaction that marks the account for deletion. */
@NamedInterface("account-deletion")
public interface ErasureTokens {
    void revokeForErasure(long accountId);
}
