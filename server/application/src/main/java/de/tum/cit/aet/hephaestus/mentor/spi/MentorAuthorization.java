package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Captures and rechecks local authority for one verified mentor audience in the caller's transaction. Only a missing or
 * a stale proof denies; a guard that a writer holds fails the caller's transaction instead, and the caller retries. No
 * operation calls a provider.
 */
public interface MentorAuthorization {
    /** Uses the verified app principal and the work scope selected by policy. */
    Optional<ScopeStamp> captureApp(long verifiedAccountId, Audience audience, @Nullable Long workWorkspaceId);

    /** Uses the verified ingress envelope. An unlinked actor or inconsistent binding cannot open a request. */
    Optional<ScopeStamp> captureSlack(VerifiedActor actor, Binding binding, Audience audience);

    /**
     * Rechecks the stored stamp and audience under their owner scope in the caller's transaction. Holds the same
     * database guards that the revocation writers use until that transaction commits. This check calls no provider.
     *
     * <p>Lock order: the dispatch fence calls this before it locks the provider store's row, the mentor source, the
     * request and the attempt, because every revocation writer takes its authority guards before those rows. An
     * implementation must lock only authority rows here, and every revocation writer must take them before any provider
     * store or mentor row. Otherwise a revoke and a dispatch can deadlock.
     */
    boolean isCurrent(ScopeStamp stamp, Audience audience);
}
