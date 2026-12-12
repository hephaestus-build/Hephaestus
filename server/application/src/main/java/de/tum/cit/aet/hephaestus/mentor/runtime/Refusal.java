package de.tum.cit.aet.hephaestus.mentor.runtime;

/** Why a runner gave up on its attempt (R2 § 2.3). */
public enum Refusal {
    /** The lease is no longer held; nothing changes. */
    STALE_ATTEMPT,
    CONSENT_CHANGED,
    PERSON_UNAVAILABLE,
    OPERATOR_STOPPED,
    UNBOUNDED,
    CAPACITY,
    LIMITS_CHANGED,
    PROVIDER_UNAVAILABLE,
    /** The team AI rule, or another authority over the work, no longer permits the call. */
    AUTHORIZATION_CHANGED,
    /** The route that the attempt froze no longer routes: its model, connection or the scope's AI choice moved. */
    NOT_ADMITTED
}
