package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/** What the dispatch grant of one model call of a personal attempt decided. */
public sealed interface PersonalGrant {
    /** The call may be sent. {@code callId} is its open usage row, which holds the call's bound against both caps. */
    record Granted(UUID callId) implements PersonalGrant {}

    /** The call is not sent. */
    record Refused(Reason reason) implements PersonalGrant {}

    /** Why a call is not sent, in the order the grant checks it. */
    enum Reason {
        /** The account is not active, or a processing control stops its data. */
        PERSON_UNAVAILABLE,
        /** The credential's claim no longer holds the attempt: a Stop, a reclaim or a lapsed lease. */
        STALE_ATTEMPT,
        /** The person's AI choice or personal scope no longer allows the route. */
        CONSENT_CHANGED,
        /**
         * The operator moved the tier's slot, changed the model's tier, disabled the model or its connection, cleared or
         * paused a cap, or the model lost a rate or a limit.
         */
        OPERATOR_STOPPED,
        /**
         * No finite bound holds the call: it has no bound, a personal call of this month has a cost that nobody knows,
         * or the row it names for reuse is not its attempt's open row.
         */
        UNBOUNDED,
        /** The call's bound does not fit under the shared cap or the account's share. */
        CAPACITY
    }
}
