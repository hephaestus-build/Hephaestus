package de.tum.cit.aet.hephaestus.ai.models.run.personal;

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
         * The caller gave no valid bound: none, a negative one, one above the ledger maximum, or a reuse row that is not
         * its attempt's open row of this or last month.
         */
        UNBOUNDED,
        /**
         * A personal call of this month has a cost that nobody knows, so no cap bounds the month. It refuses every
         * personal call until a trusted measurement prices that call, or until the month ends.
         */
        UNKNOWN_SPEND,
        /** The call's bound does not fit under the organization's limit, the shared cap or the account's share. */
        CAPACITY,
        /** The installation cannot cover the additional cost of this call. */
        INSTALLATION_CAPACITY
    }
}
