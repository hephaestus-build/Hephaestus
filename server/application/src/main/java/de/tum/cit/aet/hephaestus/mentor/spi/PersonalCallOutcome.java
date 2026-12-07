package de.tum.cit.aet.hephaestus.mentor.spi;

/** What one model call of a personal attempt ended with ({@link PersonalModelCalls#send}). */
public sealed interface PersonalCallOutcome {
    /** The provider answered the call with a success status. The ledger measures the call from that answer. */
    @SuppressWarnings("ArrayRecordComponent") // the provider's answer bytes; never compared, hashed or printed
    record Answered(byte[] body) implements PersonalCallOutcome {}

    /** The call got no answer that the attempt can use. */
    record Refused(Cause cause) implements PersonalCallOutcome {}

    /** Why the call got no answer. The runner decides whether to ask again on the same lease. */
    enum Cause {
        /** This runtime has no lease check or no grant check, so no personal call is sent. */
        UNAVAILABLE,
        /** The credential no longer holds its lease: a Stop, a reclaim, a lapsed lease or a settled request. */
        STALE_ATTEMPT,
        /** The grant that the attempt's reads need was revoked or ended. */
        GRANT_ENDED,
        /** A writer held the grant, so the grant check could not answer. Nothing was sent. */
        GRANT_BUSY,
        /** The dispatch grant refused the call: consent, the operator's model, or the personal caps. */
        NOT_GRANTED,
        /** The model's call pool had no capacity before the lease ended. Nothing was sent. */
        NO_CAPACITY,
        /** The call failed at the proxy or at its provider. The provider can have billed it. */
        FAILED
    }
}
