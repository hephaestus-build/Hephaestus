package de.tum.cit.aet.hephaestus.mentor.runtime;

/**
 * What one outcome of a review request became: written, submitted, or the reason it stayed silent (ADR 0160). The
 * request records a code for each outcome and never its text.
 */
public enum ReviewOutcome {
    WRITTEN,
    SUBMITTED,
    NOTHING_TO_SAY,
    /** A Not met result stays private only because it names no linked author: withheld feedback, not a pass. */
    NO_LINKED_AUTHOR,
    /** The review ended partial with nothing public to say: a capture or evidence failure is no pass. */
    REVIEW_PARTIAL,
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
    /** The provider refused the call because the request was too large. */
    TOO_LONG,
    /** The provider gave no answer to the call, as for a server error. */
    PROVIDER_UNAVAILABLE,
    /** The provider refused the call with a final client error, such as a revoked key. */
    PROVIDER_REFUSED,
    /** No call was due, or the request or its attempt ended before one could decide. */
    NOT_RUN,
    /** Not one of the review's own observations fits the mentor's input budget, so nothing could rest on them. */
    TOO_LARGE,
    /**
     * The model's output limit cut its last answer, so no reply could be read. A reasoning model can spend the limit on
     * its reasoning: an admin raises the model's output limit or lowers its reasoning effort.
     */
    OUTPUT_LIMIT
}
