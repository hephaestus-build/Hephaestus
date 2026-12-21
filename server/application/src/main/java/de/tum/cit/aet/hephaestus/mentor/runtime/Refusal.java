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
    /** The provider refused the model call with a final client error, such as a revoked key. */
    PROVIDER_REFUSED,
    /** The team AI rule, or another authority over the work, no longer permits the call. */
    AUTHORIZATION_CHANGED,
    /** The route that the attempt froze no longer routes: its model, connection or the scope's AI choice moved. */
    NOT_ADMITTED,
    /** Every reply that the calls gave failed its check, so nothing may be posted. */
    ANSWER_INVALID,
    /** A row that the post rests on stopped standing after the commit checked its basis, so nothing may be posted. */
    BASIS_CHANGED;

    /**
     * What a final refusal of the gateway ends the attempt with. A spent budget or epoch is a limit, and a review that
     * the guard no longer admits is a changed authorization, as the request's own authority check records it. An
     * attempt whose lease or work time already ended can commit nothing. A refused personal grant keeps its own reason,
     * and a month whose spend nobody knows is a limit. Any other final refusal is the provider's.
     */
    static Refusal ofCall(String reason) {
        return switch (reason) {
            case "PERSONAL_PERSON_UNAVAILABLE" -> PERSON_UNAVAILABLE;
            case "PERSONAL_STALE_ATTEMPT" -> STALE_ATTEMPT;
            case "PERSONAL_CONSENT_CHANGED" -> CONSENT_CHANGED;
            case "PERSONAL_OPERATOR_STOPPED" -> OPERATOR_STOPPED;
            case "PERSONAL_UNBOUNDED" -> UNBOUNDED;
            case "PERSONAL_CAPACITY" -> CAPACITY;
            case "PERSONAL_UNKNOWN_SPEND" -> LIMITS_CHANGED;
            case "AI_CHOICE" -> CONSENT_CHANGED;
            case "TEAM_AI_NOT_PERMITTED", "AUTHORITY_CHANGED", ReviewCallRefusals.GUARD_REFUSAL ->
                AUTHORIZATION_CHANGED;
            case "ROUTE_CHANGED", "PROTOCOL_UNSUPPORTED" -> NOT_ADMITTED;
            case "BUDGET", "WORK_SPENT" -> LIMITS_CHANGED;
            case "ATTEMPT_ENDED", "WORK_TIME" -> STALE_ATTEMPT;
            default -> PROVIDER_REFUSED;
        };
    }
}
