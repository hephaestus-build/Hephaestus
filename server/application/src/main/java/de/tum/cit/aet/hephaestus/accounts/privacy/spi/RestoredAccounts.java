package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Reapplies, after a database restore, the account facts that the journal recorded: a block, a session revocation, a
 * research consent withdrawal and a narrower AI choice. Each call is idempotent and writes no new journal fact: the
 * replay record already holds the original one.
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

    /**
     * Makes the narrower AI choice again, at its original time. A choice that the restored database holds from a later
     * time is the person's later answer, and it stays. A replay never permits more than the restored database does
     * (ADR 0140): {@code IN_HOUSE_ONLY} replaces only {@code CLOUD}. An account without an answer then stays without
     * one, and Hephaestus asks the person.
     *
     * @param choice {@code NO_AI} or {@code IN_HOUSE_ONLY}
     * @param wording the version of the wording that the person saw, or {@code null} when it was not recorded
     */
    void narrowAiChoiceAgain(long accountId, String choice, Instant decidedAt, @Nullable String wording);

    /**
     * Withdraws every confirmation that an AI choice also covers personal conversations. Each person confirms it again
     * before their next one.
     */
    void withdrawPersonalAiScopes();
}
