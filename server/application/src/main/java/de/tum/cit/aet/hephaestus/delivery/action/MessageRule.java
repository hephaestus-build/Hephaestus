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
 * earlier one. A complete read can clear an earlier mark. For a Slack answer that permits one more post, the first
 * post remains unconfirmed.
 *
 * <p>Each step also says what is then {@link Seen}. A new revision of an ended message starts without a mark and keeps
 * what was seen, so its attempts look for the earlier write before they write ({@link Step.LookFirst}).
 */
final class MessageRule {
    private MessageRule() {}

    /** Only an answer to a question can use an empty history to try the post once more. */
    enum SlackRetry {
        AVAILABLE,
        REPEATED,
        REMOVED,
        INELIGIBLE
    }

    /**
     * What the outbox knows about a live message.
     *
     * @param attempts the attempts so far, with the one that reports now
     * @param writeStarted the mark: a write may have reached the provider
     * @param startedEarlier an attempt before the one that reports now set the mark
     * @param seen what was seen before the attempt that reports now
     * @param leasedUntil the end of the lease; null when no attempt holds the message
     * @param startBefore the last time to start the first write, and every write of a removal; null when there is none,
     *     or when something that is wanted there started
     * @param checkPending the message waits for its restore check
     * @param restored a restore marked the message
     */
    record Message(
            ActionKind kind,
            Wanted wanted,
            int attempts,
            int maxAttempts,
            boolean writeStarted,
            boolean startedEarlier,
            Seen seen,
            @Nullable Instant leasedUntil,
            @Nullable Instant startBefore,
            boolean checkPending,
            boolean restored,
            SlackRetry slackRetry,
            Instant now) {
        /** A later refusal or withdrawal cannot establish what happened to the first Slack post. */
        Step.End stop(ActionState state, ActionStopReason reason, Seen outcome) {
            if (kind.absence() == ActionKind.Absence.EFFECT_CAN_BE_DELETED
                    && seen == Seen.UNKNOWN
                    && (wanted == Wanted.PRESENT || (wanted == Wanted.NOT_SENT && slackRetry == SlackRetry.REPEATED)))
                return new Step.End(ActionState.UNCERTAIN, ActionStopReason.WRITE_UNCONFIRMED, Seen.UNKNOWN);
            return new Step.End(state, reason, outcome);
        }
    }

    sealed interface Step {
        /** Nothing was written: the next attempt writes. */
        record Write() implements Step {}

        /**
         * An earlier revision may have reached the provider: the next attempt looks for its effect, and writes unless it
         * finds it.
         */
        record LookFirst() implements Step {}

        /** A write of this revision may have reached the provider: the next attempt reads first. */
        record ReadFirst() implements Step {}

        /**
         * @param keepsMark the next attempt reads first
         * @param counts the attempt is spent
         * @param repeatAnswer reserve the one further post of a Slack answer
         * @param movesStartBefore the wait moves the last time to start the first write, also for the actions behind it in
         *     its lane
         */
        record Wait(
                Duration after,
                boolean keepsMark,
                boolean counts,
                Seen seen,
                boolean movesStartBefore,
                boolean repeatAnswer)
                implements Step {}

        /** The restore check decides. The attempt is not spent. */
        record Check(Duration after, boolean keepsMark, Seen seen) implements Step {}

        /** {@link ActionState#UNCERTAIN} says that nobody knows whether the message arrived. */
        record End(ActionState state, ActionStopReason reason, Seen seen) implements Step {}
    }

    /** How an attempt that may write begins. */
    static Step begin(boolean writeStarted, Seen seen) {
        if (writeStarted) return new Step.ReadFirst();
        return seen == Seen.NOTHING ? new Step.Write() : new Step.LookFirst();
    }

    /** The step of a message that no attempt reports on: it waits for its first attempt, or its lease ran out. */
    static Step due(Message message) {
        Instant leasedUntil = message.leasedUntil();
        if (leasedUntil != null && leasedUntil.isAfter(message.now()))
            return new Step.Wait(
                    Duration.between(message.now(), leasedUntil),
                    message.writeStarted(),
                    true,
                    message.seen(),
                    false,
                    false);
        if (message.wanted() == Wanted.NOT_SENT)
            return message.stop(ActionState.CANCELLED, ActionStopReason.WITHDRAWN, message.seen());
        if (message.checkPending()) return new Step.Check(Duration.ZERO, message.writeStarted(), message.seen());
        Instant startBefore = message.startBefore();
        boolean expired = startBefore != null && !startBefore.isAfter(message.now());
        // A removal keeps its last time once it started, and no delete starts after it.
        if (message.writeStarted())
            return exhausted(message) || message.kind().atMostOnce() || (expired && message.wanted() == Wanted.GONE)
                    ? message.stop(ActionState.UNCERTAIN, ActionStopReason.LEASE_LOST_AFTER_WRITE, Seen.UNKNOWN)
                    : begin(true, message.seen());
        // Expiry goes first, so an expired message that wrote nothing ends EXPIRED also at its last attempt.
        if (expired)
            return message.stop(
                    ActionState.CANCELLED,
                    message.restored() ? ActionStopReason.RESTORE_HELD : ActionStopReason.EXPIRED,
                    message.seen());
        return leasedUntil != null && exhausted(message)
                ? message.stop(ActionState.FAILED, ActionStopReason.ATTEMPTS_EXHAUSTED, message.seen())
                : begin(false, message.seen());
    }

    /** The step after an attempt reported; null when the attempt no longer holds the message. */
    static @Nullable Step after(Message message, ActionResult result) {
        // The message has no mark, so the attempt wrote nothing. It can have found the effect of an earlier revision.
        if (message.wanted() == Wanted.NOT_SENT && !(result instanceof ActionResult.Abandoned))
            return message.stop(
                    ActionState.CANCELLED,
                    ActionStopReason.WITHDRAWN,
                    result instanceof ActionResult.Done ? Seen.UNKNOWN : message.seen());
        return switch (result) {
            case ActionResult.Done _ ->
                new Step.End(ActionState.DONE, ActionStopReason.COMPLETED, Seen.confirmed(message.wanted()));
            case ActionResult.Retry retry -> pause(message, retry.after(), message.startedEarlier(), true);
            case ActionResult.NotWritten refused -> pause(message, refused.after(), message.startedEarlier(), false);
            case ActionResult.Defer defer -> pause(message, defer.after(), message.writeStarted(), false);
            case ActionResult.ToolPaused paused -> {
                var step = pause(message, paused.after(), message.writeStarted(), false);
                yield step instanceof Step.Wait wait
                        ? new Step.Wait(wait.after(), wait.keepsMark(), wait.counts(), wait.seen(), true, false)
                        : step;
            }
            case ActionResult.Reread reread -> pause(message, reread.after(), true, true);
            case ActionResult.Absent absent
            when message.kind().absence() == ActionKind.Absence.EFFECT_CAN_BE_DELETED ->
                message.slackRetry() == SlackRetry.AVAILABLE
                                && !message.restored()
                                && message.wanted() == Wanted.PRESENT
                                && message.startedEarlier()
                                && !exhausted(message)
                        ? new Step.Wait(absent.after(), false, absent.counts(), Seen.UNKNOWN, false, true)
                        : end(message, ActionState.UNCERTAIN, ActionStopReason.WRITE_UNCONFIRMED, true);
            case ActionResult.Absent absent ->
                message.kind().absence() == ActionKind.Absence.PROVES_NO_WRITE
                        ? pause(message, absent.after(), false, absent.counts(), Seen.NOTHING)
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
        return pause(message, after, keepsMark, counts, keepsMark ? Seen.UNKNOWN : message.seen());
    }

    private static Step pause(Message message, Duration after, boolean keepsMark, boolean counts, Seen seen) {
        boolean last =
                (counts && exhausted(message)) || (keepsMark && message.kind().atMostOnce());
        if (!last) return new Step.Wait(after, keepsMark, counts, seen, false, false);
        if (message.checkPending()) return new Step.Check(after, keepsMark, seen);
        return keepsMark
                ? new Step.End(ActionState.UNCERTAIN, ActionStopReason.WRITE_UNCONFIRMED, seen)
                : message.stop(ActionState.FAILED, ActionStopReason.ATTEMPTS_EXHAUSTED, seen);
    }

    /** The barrier itself can cause such an end, so a pending restore check decides instead. */
    private static Step end(Message message, ActionState state, ActionStopReason reason, boolean keepsMark) {
        Seen seen = keepsMark || state == ActionState.UNCERTAIN ? Seen.UNKNOWN : message.seen();
        return message.checkPending()
                ? new Step.Check(Duration.ZERO, keepsMark, seen)
                : message.stop(state, reason, seen);
    }

    private static boolean exhausted(Message message) {
        return message.attempts() >= message.maxAttempts();
    }
}
