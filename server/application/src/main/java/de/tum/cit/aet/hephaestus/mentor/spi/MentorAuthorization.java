package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Captures and rechecks local authority for one verified mentor audience in the caller's transaction. Only a missing or
 * a stale proof refuses. A guard that a writer holds is no refusal: the implementation reads it again a bounded number
 * of times, and then answers busy. A busy answer leaves the caller's transaction usable. The caller must not treat it
 * as a refusal: it rolls back and runs the work again later. No operation calls a provider.
 *
 * <p>The caller says what a busy answer does to its work ({@link OnBusy}), because only its retry policy knows.
 * Operators count the busy answers that failed work, not those after which a caller tries again within its own short
 * limit.
 */
public interface MentorAuthorization {
    /** Uses the verified app principal and the work scope selected by policy. A busy answer fails the work. */
    default Capture captureApp(long verifiedAccountId, Audience audience, @Nullable Long workWorkspaceId) {
        return captureApp(verifiedAccountId, audience, workWorkspaceId, OnBusy.FAIL_WORK);
    }

    /** As {@link #captureApp(long, Audience, Long)}, with what a busy answer does to the caller's work. */
    Capture captureApp(long verifiedAccountId, Audience audience, @Nullable Long workWorkspaceId, OnBusy onBusy);

    /**
     * Uses the verified ingress envelope. An unlinked actor or inconsistent binding cannot open a request. In a
     * one-to-one DM, the person's active personal context grant puts its generation in the stamp's consent epoch; without
     * one the request opens on the default closed list.
     */
    Capture captureSlack(VerifiedActor actor, Binding binding, Audience audience);

    /**
     * Rechecks the stored stamp and audience under their owner scope in the caller's transaction. Holds the same
     * database guards that the revocation writers use until that transaction commits. This check calls no provider.
     *
     * <p>Lock order: the dispatch fence calls this before it locks the provider store's row, the mentor source, the
     * request and the attempt, because every revocation writer takes its authority guards before those rows. An
     * implementation must lock only authority rows here, and every revocation writer must take them before any provider
     * store or mentor row. Otherwise a revoke and a dispatch can deadlock.
     */
    default Recheck recheck(ScopeStamp stamp, Audience audience) {
        return recheck(stamp, audience, OnBusy.FAIL_WORK);
    }

    /** As {@link #recheck(ScopeStamp, Audience)}, with what a busy answer does to the caller's work. */
    Recheck recheck(ScopeStamp stamp, Audience audience, OnBusy onBusy);

    /** What a busy answer does to the caller's work. Only the count of busy answers depends on it. */
    enum OnBusy {
        /** The work fails, and runs again later. */
        FAIL_WORK,
        /** The caller tries again within its own short limit; its last try passes {@link #FAIL_WORK}. */
        RETRY
    }

    /** The result of a capture. */
    sealed interface Capture {
        /** The audience's authority holds, and the stamp records it. */
        record Stamped(ScopeStamp stamp) implements Capture {}

        /** A proof is missing: the request is not authorized. */
        record Refused() implements Capture {}

        /** A writer held a guard through every read. Not a refusal. */
        record Busy() implements Capture {}

        /** The stamp, if the capture stamped one. */
        default Optional<ScopeStamp> stamped() {
            return this instanceof Stamped(ScopeStamp stamp) ? Optional.of(stamp) : Optional.empty();
        }
    }

    /** The result of a recheck. */
    enum Recheck {
        /** Every guard proves the stamp, and the caller's transaction holds them. */
        CURRENT,
        /** A proof is missing or newer than the stamp. */
        STALE,
        /** A writer held a guard through every read. Not a refusal. */
        BUSY,
        /**
         * Every other guard proves the stamp, and the caller's transaction holds them, but the personal grant that the
         * stamp names no longer holds: revoked, granted again at another generation, or held by a writer that ended
         * it. Not a refusal: the request goes on with the default closed list, and nothing read under the grant may
         * reach the answer.
         */
        GRANT_ENDED
    }
}
