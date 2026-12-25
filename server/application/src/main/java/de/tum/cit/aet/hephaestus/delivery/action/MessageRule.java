package de.tum.cit.aet.hephaestus.delivery.action;

import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Decides what happens next with a message: values in, one step out. {@link ActionStore} reads the values under the row
 * lock and writes the step. The statements of {@link AgentActionRepository} choose the due rows and compare the epoch.
 *
 * <p>The mark says that a write may have reached the provider, so the next attempt reads first. A refusal of the
 * provider proves only that the attempt that reports now wrote nothing: it clears a mark that this attempt set, never an
 * earlier one. Only a kind with {@link ActionKind#absenceProvable()} loses an earlier mark, after a complete read.
 */
final class MessageRule {
    private MessageRule() {}

    /**
     * What the outbox knows about a live message.
     *
     * @param attempts the attempts so far, with the one that reports now
     * @param writeStarted the mark: a write may have reached the provider
     * @param startedEarlier an attempt before the one that reports now set the mark
     * @param leasedUntil the end of the lease; null when no attempt holds the message
     * @param startBefore the last time to start the first write; null when there is none, or when it started
     * @param checkPending the message waits for its restore check
     * @param restored a restore marked the message
     */
    record Message(
            ActionKind kind,
            int attempts,
            int maxAttempts,
            boolean writeStarted,
            boolean startedEarlier,
            @Nullable Instant leasedUntil,
            @Nullable Instant startBefore,
            boolean checkPending,
            boolean restored,
            Instant now) {}

    sealed interface Step {
        /** Nothing was written: the next attempt writes. */
        record Write() implements Step {}

        /** A write may have reached the provider: the next attempt reads first. */
        record ReadFirst() implements Step {}

        /**
         * @param keepsMark the next attempt reads first
         * @param counts the attempt is spent
         */
        record Wait(Duration after, boolean keepsMark, boolean counts) implements Step {}

        /** The restore check decides. The attempt is not spent. */
        record Check(Duration after, boolean keepsMark) implements Step {}

        /** {@link ActionState#UNCERTAIN} says that nobody knows whether the message arrived. */
        record End(ActionState state, ActionStopReason reason) implements Step {}
    }

    /** The step of a message that no attempt reports on: it waits for its first attempt, or its lease ran out. */
    static Step due(Message message) {
        Instant leasedUntil = message.leasedUntil();
        if (leasedUntil != null && leasedUntil.isAfter(message.now()))
            return new Step.Wait(Duration.between(message.now(), leasedUntil), message.writeStarted(), true);
        if (message.checkPending()) return new Step.Check(Duration.ZERO, message.writeStarted());
        if (message.writeStarted())
            return exhausted(message) || message.kind().atMostOnce()
                    ? new Step.End(ActionState.UNCERTAIN, ActionStopReason.LEASE_LOST_AFTER_WRITE)
                    : new Step.ReadFirst();
        // Expiry goes first, so an expired message that wrote nothing ends EXPIRED also at its last attempt.
        Instant startBefore = message.startBefore();
        if (startBefore != null && !startBefore.isAfter(message.now()))
            return new Step.End(
                    ActionState.CANCELLED,
                    message.restored() ? ActionStopReason.RESTORE_HELD : ActionStopReason.EXPIRED);
        return leasedUntil != null && exhausted(message)
                ? new Step.End(ActionState.FAILED, ActionStopReason.ATTEMPTS_EXHAUSTED)
                : new Step.Write();
    }

    /** The step after an attempt reported; null when the attempt no longer holds the message. */
    static @Nullable Step after(Message message, ActionResult result) {
        return switch (result) {
            case ActionResult.Done _ -> new Step.End(ActionState.DONE, ActionStopReason.COMPLETED);
            case ActionResult.Retry retry -> pause(message, retry.after(), message.startedEarlier(), true);
            case ActionResult.NotWritten refused -> pause(message, refused.after(), message.startedEarlier(), false);
            case ActionResult.Defer defer -> pause(message, defer.after(), message.writeStarted(), false);
            case ActionResult.Reread reread -> pause(message, reread.after(), true, true);
            case ActionResult.Absent absent ->
                message.kind().absenceProvable()
                        ? pause(message, absent.after(), false, absent.counts())
                        : pause(message, absent.after(), true, true);
            case ActionResult.Uncertain uncertain ->
                end(message, ActionState.UNCERTAIN, uncertain.reason(), message.writeStarted());
            case ActionResult.Failed failed ->
                end(message, ActionState.FAILED, failed.reason(), message.startedEarlier());
            case ActionResult.Cancelled cancelled ->
                end(message, ActionState.CANCELLED, cancelled.reason(), message.startedEarlier());
            case ActionResult.Abandoned _ -> null;
        };
    }

    /**
     * What an attempt that broke off without an answer reports.
     *
     * @param mayHaveWritten this attempt or an earlier one started a write
     * @param limit how long the provider refuses every call; null when no limit broke the attempt off
     */
    static ActionResult brokeOff(ActionKind kind, boolean mayHaveWritten, Duration backoff, @Nullable Duration limit) {
        if (!mayHaveWritten) return limit != null ? new ActionResult.Defer(limit) : new ActionResult.Retry(backoff);
        if (kind.atMostOnce()) return new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
        return new ActionResult.Reread(limit != null && limit.compareTo(backoff) > 0 ? limit : backoff);
    }

    /** Waits, or ends when no attempt may follow: the last one is spent, or nobody can read the message back. */
    private static Step pause(Message message, Duration after, boolean keepsMark, boolean counts) {
        boolean last =
                (counts && exhausted(message)) || (keepsMark && message.kind().atMostOnce());
        if (!last) return new Step.Wait(after, keepsMark, counts);
        if (message.checkPending()) return new Step.Check(after, keepsMark);
        return keepsMark
                ? new Step.End(ActionState.UNCERTAIN, ActionStopReason.WRITE_UNCONFIRMED)
                : new Step.End(ActionState.FAILED, ActionStopReason.ATTEMPTS_EXHAUSTED);
    }

    /** The barrier itself can cause such an end, so a pending restore check decides instead. */
    private static Step end(Message message, ActionState state, ActionStopReason reason, boolean keepsMark) {
        return message.checkPending() ? new Step.Check(Duration.ZERO, keepsMark) : new Step.End(state, reason);
    }

    private static boolean exhausted(Message message) {
        return message.attempts() >= message.maxAttempts();
    }
}
