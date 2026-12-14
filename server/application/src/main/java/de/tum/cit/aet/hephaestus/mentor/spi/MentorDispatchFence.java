package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/**
 * The dispatch fence of a mentor attempt's model call, for the proxy's send: it runs {@code send} only while the attempt
 * may still call, and holds what it checked until {@code send} returns, so a Stop, a reclaim, a commit, a consent change
 * or an erasure waits for the send or refuses it. Only a personal review attempt can pass.
 */
public interface MentorDispatchFence {
    /**
     * Runs {@code send} in a transaction that holds the person-data copy fence shared, then the attempt's fence: a live
     * lease at {@code leaseEpoch} on the frozen route of {@code modelId} and {@code connectionId}, the owner's
     * authority over the review, and what {@code session} read.
     */
    Admission send(
            UUID attemptId,
            long leaseEpoch,
            long modelId,
            long connectionId,
            ReviewModelCalls.Session session,
            Runnable send);

    /** Whether the call was sent. */
    enum Admission {
        SENT,
        /** The attempt may no longer call; nothing was sent. */
        ENDED,
        /** A writer holds a lock the fence needs; nothing was sent, and the call may ask again. */
        BUSY
    }
}
