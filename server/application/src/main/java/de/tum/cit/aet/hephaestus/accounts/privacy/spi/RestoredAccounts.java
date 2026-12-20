package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Reapplies, after a database restore, the account facts that the journal recorded: a block, a session revocation and
 * a research consent withdrawal. Each call is idempotent and writes no new journal fact: the replay record already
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
     * Withdraws research participation again, when the current decision is still a grant made at or before the
     * withdrawal. A grant after it is the person's later answer, and it stays.
     */
    void withdrawConsentAgain(long accountId, Instant withdrawnAt);
}
