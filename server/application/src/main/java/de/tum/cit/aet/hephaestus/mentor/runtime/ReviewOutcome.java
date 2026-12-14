package de.tum.cit.aet.hephaestus.mentor.runtime;

/**
 * What one outcome of a review request became: written, submitted, or the reason it stayed silent (ADR 0160). The
 * request records a code for each outcome and never its text.
 */
public enum ReviewOutcome {
    WRITTEN,
    SUBMITTED,
    NOTHING_TO_SAY,
    SUPERSEDED,
    NOT_ENABLED,
    OWNER_UNAVAILABLE,
    OWNER_DISMISSED,
    GATE_REFUSED,
    TEXT_INVALID,
    VERSION_MOVED,
    CHECK_REFUSED,
    HANDOFF_EXPIRED,
    NO_CHECK_IN,
    ANSWER_INVALID,
    DIGEST_CONFLICT,
    /** The model gateway refused the call: a spent or held budget, or the attempt's call bound. */
    LIMIT_REACHED,
    /** The model gateway refused the call: its time ran out. */
    TIMED_OUT,
    /** The model gateway refused the call: the gateway or the provider had no capacity for it. */
    NO_CAPACITY,
    /** The model gateway refused the call: the provider named the request too large, or its answer was too large. */
    TOO_LONG,
    /** The model gateway refused the call: any other error of the provider. */
    PROVIDER_UNAVAILABLE,
    /** No call was due, or the request failed before one could decide. */
    NOT_RUN
}
