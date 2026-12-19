package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.util.UUID;

/**
 * Holds an account against a concurrent change of its standing while the caller acts for it with a session, as a
 * token issuance does. Kept apart from {@link AccountDirectory}, which reads and edits account settings.
 */
public interface AccountIssuanceHolds {
    /** How {@link #tryHoldForIssuance} found the account and the session that sent the request. */
    enum IssuanceHold {
        HELD,
        /** Another transaction changes the account now, such as a sign-out, a block or an erasure step. */
        BUSY,
        ACCOUNT_NOT_ACTIVE,
        SESSION_ENDED
    }

    /** Waits for earlier account writes. Use only before locking settings in the caller's transaction. */
    boolean holdActiveAccount(long accountId);

    /** As for session issuance, but a host has no session to recheck: the account only. */
    IssuanceHold tryHoldForIssuance(long accountId);

    /**
     * Share-locks the account in the caller's transaction, as every token issuance does, without waiting, then reads
     * the session's token again. A sign-out takes the conflicting lock: one that committed before has ended the
     * session here, one in progress answers {@link IssuanceHold#BUSY}, and one that starts later waits for the caller.
     * It does not wait because an account writer, such as an erasure step, can lock the account before the caller's
     * workspace, which the caller holds already.
     */
    IssuanceHold tryHoldForIssuance(long accountId, UUID sessionTokenId);
}
