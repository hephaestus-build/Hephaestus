package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Reapplies, after a database restore, the account facts that the journal recorded: a block, a session revocation, a
 * deleted login provider and a research consent withdrawal. Each call is idempotent and writes no new journal fact: the replay record already
 * holds the original one.
 */
public interface RestoredAccounts {

    /**
     * Blocks the account again. An account that is no longer active stays as it is. There is no last-admin check: the
     * restore lost the block, not the decision.
     */
    void blockAgain(long accountId);

    /**
     * Ends again what a revocation ended, at its original time.
     *
     * @param target {@code ACCOUNT}, {@code SESSION}, {@code BROWSER_SESSION}, {@code TOKEN} or {@code MCP_GRANT}
     * @param credential the session, browser session, token or grant that the target names; null for {@code ACCOUNT}
     * @param keepTokenId for {@code ACCOUNT}: the browser token that the revocation kept
     * @param keepSessionId for {@code ACCOUNT}: the installed-client session that the revocation kept
     */
    void revokeAgain(
            long accountId,
            Instant through,
            String target,
            @Nullable UUID credential,
            @Nullable UUID keepTokenId,
            @Nullable UUID keepSessionId);

    /**
     * Turns off the login provider that an admin deleted, also when it is the last one that is on, and clears the
     * identifiers that its people signed in with. It keeps the provider, so an admin can turn it on again. It also ends
     * the sessions of each account that no other enabled login provider signs in. It changes nothing when the restore has
     * no provider with this ID: a provider that an admin added again has another one.
     *
     * @param through the restore holds no session from after the deletion, so this is at or after the recovery point
     */
    void turnOffLoginProviderAgain(long loginProviderId, Instant through);

    /** Whether a login provider that is on can still sign somebody in. */
    boolean hasSignInProvider();

    /**
     * Withdraws research participation again, when the current decision is still a grant made at or before the
     * withdrawal. A grant after it is the person's later answer, and it stays.
     */
    void withdrawConsentAgain(long accountId, Instant withdrawnAt);
}
