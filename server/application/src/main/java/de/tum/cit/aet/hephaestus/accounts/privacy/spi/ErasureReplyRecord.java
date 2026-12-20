package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What the delete that {@link ErasureReplyQueue} queued reports about its reply. The erasure decides from it. */
public interface ErasureReplyRecord {
    /**
     * Starts an attempt of the delete: records the first attempt's database time once, and returns the reply. Empty when
     * the request completed or the delete already has an outcome.
     */
    Optional<Attempt> begin(UUID reply);

    /** Records the latest "not now" code of a delete that may still run. */
    void note(UUID reply, String code);

    /** Records what the delete came to, once. */
    void settle(UUID reply, Outcome outcome, @Nullable String code);

    /**
     * Gives an outcome to a delete whose action ended without one: the reaper, the outbox's own attempt cap, or an
     * exception after the write started. Runs in the transaction that ended the action.
     */
    void ended(UUID reply, Outcome outcome);

    /** The reply that an action deletes, as its attempt starts. */
    record Attempt(long workspaceId, String locator, Instant deadline, Instant now) {}

    /** What a delete came to. Only {@link #DELETED} and {@link #ALREADY_GONE} say that the reply is gone. */
    enum Outcome {
        DELETED,
        ALREADY_GONE,
        /** Slack no longer shows the channel to the app: the reply may still be there. */
        NOT_CONFIRMED_GONE,
        NOT_DELETABLE,
        /** Every attempt in the 24 hours after the first one answered "not now". */
        DELETE_RETRY_EXHAUSTED,
        /** No Slack connection runs on this server any more. */
        NOT_CONFIGURED;

        public boolean removed() {
            return this == DELETED || this == ALREADY_GONE;
        }
    }
}
