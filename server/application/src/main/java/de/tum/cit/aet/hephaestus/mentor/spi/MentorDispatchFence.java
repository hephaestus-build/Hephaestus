package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/**
 * The dispatch fence of a mentor attempt's model call, for the proxy's send: it runs {@code send} only while the attempt
 * may still call, and holds what it checked until {@code send} returns, so a Stop, a reclaim, a commit, a consent change
 * or an erasure waits for the send or refuses it. Only a review attempt can pass, a person's or a team's.
 */
public interface MentorDispatchFence {
    /**
     * Runs {@code send} in a transaction that holds the person-data copy fence shared, then the attempt's fence: a live
     * lease at {@code leaseEpoch} on the frozen route of {@code modelId} and {@code connectionId} in {@code catalog}, and the owner's or
     * the team's authority over the review.
     */
    Admission send(
            UUID attemptId, long leaseEpoch, ModelCatalog catalog, long modelId, long connectionId, Runnable send);

    /** Whether the call was sent. */
    enum Admission {
        SENT,
        /** The attempt may no longer call; nothing was sent. */
        ENDED,
        /** A writer holds a lock the fence needs; nothing was sent, and the call may ask again. */
        BUSY
    }
}
