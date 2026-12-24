package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Reapplies, after a database restore, the account facts that the journal recorded: a block, a session revocation, a
 * deleted login provider, a research consent withdrawal and a narrower AI choice. Each call is idempotent and writes no
 * new journal fact: the replay record already holds the original one.
 */
public interface RestoredAccounts {

    /**
     * Blocks the account again, also one that waits for its first sign-in. An account whose erasure started stays as it
     * is. There is no last-admin check: the restore lost the block, not the decision.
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

    /**
     * Makes the narrower AI choice again for every account that a fact reaches, at its original time. The account that
     * the fact names keeps only a later choice of its own. An account that nobody signed in to also stays as it is when
     * another reached account holds a later choice, which is the person's later answer. {@code IN_HOUSE_ONLY}
     * replaces {@code CLOUD} and a missing answer, which does not limit team reviews, but never {@code NO_AI}
     * (ADR 0140, update of 2026-12-24).
     *
     * @param accountId the account that the fact names
     * @param reached that account and the others that hold the person's identities
     * @param choice {@code NO_AI} or {@code IN_HOUSE_ONLY}
     * @param wording the version of the wording that the person saw, or {@code null} when it was not recorded
     */
    void narrowAiChoiceAgain(
            long accountId, List<Long> reached, String choice, Instant decidedAt, @Nullable String wording);

    /**
     * Withdraws every confirmation that an AI choice also covers personal conversations. Each person confirms it again
     * before their next one.
     */
    void withdrawPersonalAiScopes();
}
