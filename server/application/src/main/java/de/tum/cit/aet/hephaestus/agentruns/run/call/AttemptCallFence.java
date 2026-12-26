package de.tum.cit.aet.hephaestus.agentruns.run.call;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;

/**
 * Sends a call's request while the owner's locks hold, so a stop, a consent change or an erasure waits for the send or
 * refuses it.
 */
public interface AttemptCallFence extends CallOwner {
    /**
     * Runs {@code send} on the calling thread only while the attempt may still call {@code model}. The answer names no
     * reason for a refusal: {@link AttemptCallScope#refusal} does, without a lock.
     */
    Sent send(CallAttempt attempt, ModelTarget model, Runnable send);

    enum Sent {
        SENT,
        /** The fence has no answer now, as when a writer holds a lock. Nothing was sent, and the call may ask again. */
        BUSY,
        /** The attempt may no longer call. Nothing was sent. */
        ENDED
    }
}
