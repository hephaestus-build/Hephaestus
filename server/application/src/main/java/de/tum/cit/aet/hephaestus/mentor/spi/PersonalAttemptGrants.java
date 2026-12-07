package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * The per-binding grant of ADR 0161 before each model call of a personal attempt. The proxy asks it before every call,
 * beside {@link PersonalAttemptLeases#isCurrent}, so a revoke stops the next call of a running attempt and not only its
 * next prepare or commit. It only answers: the narrowing and the requeue stay with prepare and the commit.
 */
public interface PersonalAttemptGrants {
    /**
     * Whether the grant still allows the attempt's next call. An attempt that froze no read under a grant answers
     * {@link GrantCheck#NOT_NEEDED} with no grant read. Otherwise the grant must hold at the generation that the stamp
     * named. It runs in its own short transaction, never inside the attempt lock. A revoke that commits after this
     * answer and before the provider returns is not stopped: that is the accepted bound.
     */
    GrantCheck beforeCall(PersonalAttemptCredential credential);

    /** The answer for the next call. Only {@link #NOT_NEEDED} and {@link #HELD} let it go out. */
    enum GrantCheck {
        /** The attempt froze no read that only the grant allows. */
        NOT_NEEDED,
        /** The grant holds at the stamp's generation. */
        HELD,
        /** The grant was revoked, granted again at another generation, or ended by new terms. Refused. */
        ENDED,
        /** A writer holds the grant row. Refused; the runner tries again, and never passes the call. */
        BUSY;

        public boolean allowsCall() {
            return this == NOT_NEEDED || this == HELD;
        }
    }
}
