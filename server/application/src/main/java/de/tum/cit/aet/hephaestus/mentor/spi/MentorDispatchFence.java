package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/**
 * The dispatch fence of a mentor attempt's model call, for the proxy's send: it runs {@code send} only while the attempt
 * may still call, and holds what it checked until {@code send} returns, so a Stop, a reclaim, a commit, a consent change
 * or an erasure waits for the send or refuses it. Only a review attempt can pass, a person's or a board's.
 */
public interface MentorDispatchFence {
    /**
     * Runs {@code send} in a transaction that holds the person-data copy fence shared, then the attempt's fence: a live
     * lease at {@code leaseEpoch} on a frozen route of the model and connection of {@code route} in its catalog, the
     * owner's or the board's authority over the review, and what {@code session} read. The fence takes the workspace
     * from the attempt, not from {@code route}.
     */
    Admission send(UUID attemptId, long leaseEpoch, FrozenRoute route, ReviewModelCalls.Session session, Runnable send);

    /** Whether the call was sent. */
    enum Admission {
        SENT,
        /** The attempt may no longer call; nothing was sent. */
        ENDED,
        /** A writer holds a lock the fence needs; nothing was sent, and the call may ask again. */
        BUSY
    }
}
