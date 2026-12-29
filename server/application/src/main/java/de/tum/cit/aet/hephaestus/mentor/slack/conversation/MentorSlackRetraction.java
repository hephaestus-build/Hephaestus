package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.SlackRefusal;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.ObservationTarget;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import de.tum.cit.aet.hephaestus.mentor.spi.RestoreReadback;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.LongPredicate;

/** Removes the post of an earlier mentor effect from its pinned Slack DM route, for a retraction effect. */
final class MentorSlackRetraction {
    private static final Duration DELETED_QUESTION_AGE_LIMIT = Duration.ofHours(24);
    // Slack's free plan hides a message after 90 days, from its history and its answers, and still keeps it.
    private static final Duration ABSENCE_PROVABLE = Duration.ofDays(89);
    // A retraction waits for its original to settle, for up to days, and nobody waits for it.
    private static final Duration RETRACT_WAIT = Duration.ofMinutes(1);
    private static final Duration SILENCED_WAIT = Duration.ofMinutes(5);

    private final BiFunction<Route, ConnectionPurpose, Optional<SlackMessageService.BoundRoute>> bind;
    private final LongPredicate workspaceActive;
    private final Clock clock;
    private final MentorSlackWire wire;

    MentorSlackRetraction(
            BiFunction<Route, ConnectionPurpose, Optional<SlackMessageService.BoundRoute>> bind,
            LongPredicate workspaceActive,
            Clock clock,
            MentorSlackWire wire) {
        this.bind = bind;
        this.workspaceActive = workspaceActive;
        this.clock = clock;
        this.wire = wire;
    }

    /**
     * Deletes the post that the original effect made on this route: at its receipt, or else where readback finds its
     * delivery key. It reads neither the asker nor the question, which may both be gone, and shows nobody anything, so it
     * proves no readers.
     */
    ActionResult retract(ActionAttempt attempt, MentorEffectProof proof, ObservationTarget target) {
        var route = target.route();
        var observed = new ProviderObservation(
                target.ref(),
                route.fingerprint(),
                route.nativeAskerId(),
                Set.of(),
                target.readerEpoch(),
                clock.instant());
        return wire.proved(attempt, proof, target, observed, RETRACT_WAIT, allowed -> {
            if (!(allowed.render() instanceof RenderProjection.Retract retract)) {
                return MentorSlackWire.refused(attempt, ProofRefusal.OBSERVATION_MISMATCH);
            }
            var deadline = allowed.intent().deadline();
            var ts = retract.originalProviderRef();
            // A receipt that names no time names no message that this adapter could judge or delete.
            if (ts != null && SlackTs.toInstant(ts) == null) return MentorSlackWire.unconfirmed();
            if (!attempt.writeStarted() && ts != null && tooOld(retract.reason(), ts))
                return kept(DeleteRefusal.TOO_OLD);
            Optional<SlackMessageService.BoundRoute> binding;
            try {
                binding = bind.apply(
                        route,
                        retract.reason() == RetractReason.ERASURE
                                ? ConnectionPurpose.PERSON_ERASURE
                                : ConnectionPurpose.WORK);
            } catch (MissingCredentialKeyException missing) {
                return await(attempt, retract.reason(), deadline, ActionStopReason.NOT_CONFIGURED);
            } catch (CredentialUnreadableException unreadable) {
                return attempt.writeStarted()
                        ? MentorSlackWire.unconfirmed()
                        : kept(DeleteRefusal.CREDENTIAL_UNREADABLE);
            }
            if (binding.isEmpty() && waitsForResume(retract.reason(), route)) {
                return await(attempt, retract.reason(), deadline, ActionStopReason.WORKSPACE_INACTIVE);
            }
            if (binding.isEmpty()) {
                return attempt.writeStarted() ? MentorSlackWire.unconfirmed() : kept(DeleteRefusal.NO_CONNECTION);
            }
            var bound = binding.get();
            // Deleting twice is harmless, so an erasure deletes at its receipt again and reads nothing back.
            if (ts == null || (attempt.writeStarted() && retract.reason() == RetractReason.QUESTION_DELETED)) {
                SlackMessageService.Matches found;
                try {
                    found = bound.readPost(retract.originalKey(), MentorSlackWire.READBACK_PAGES);
                } catch (SlackSendException unavailable) {
                    if (unavailable.isNotConnected() && waitsForResume(retract.reason(), route)) {
                        return await(attempt, retract.reason(), deadline, ActionStopReason.WORKSPACE_INACTIVE);
                    }
                    return wire.unreadable(attempt, deadline, unavailable);
                }
                if (found.more() || found.ts().size() > 1) return MentorSlackWire.unconfirmed();
                if (found.ts().isEmpty()) return absent(ts != null ? ts : route.sourceTs());
                var post = found.ts().getFirst();
                if (ts != null && !ts.equals(post)) return MentorSlackWire.unconfirmed();
                if (attempt.writeStarted()) return stillThere(deadline);
                ts = post;
                if (tooOld(retract.reason(), ts)) return kept(DeleteRefusal.TOO_OLD);
            }
            return delete(route, retract.reason(), wire.fence(attempt, proof, observed, allowed), bound, ts);
        });
    }

    /**
     * A restore check of a retract, with the meaning of a post check inverted: an absent post is a done removal, and a
     * post that is still there makes the retract run. Without the original's receipt, a done removal would settle as
     * unconfirmed, so the retract runs instead, reads the same absence and ends {@code ABSENT}. With a receipt, a read
     * that proves nothing lets the retract run too: it deletes at the receipt and applies its own age rules.
     */
    CheckResult check(RestoreReadback target, SlackMessageService.Matches found) {
        var ts = target.providerRef();
        if (ts == null) {
            return found.more() || found.ts().size() > 1 ? unprovable() : new CheckResult.Absent();
        }
        // A receipt that names no time names no message; the retract ends unconfirmed on it too.
        var posted = SlackTs.toInstant(ts);
        if (posted == null || found.ts().size() > 1) return unprovable();
        if (found.ts().size() == 1) return ts.equals(found.ts().getFirst()) ? new CheckResult.Absent() : unprovable();
        if (found.more() || posted.plus(ABSENCE_PROVABLE).isBefore(clock.instant())) return new CheckResult.Located();
        return new CheckResult.Found(ts);
    }

    private static CheckResult unprovable() {
        return new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name());
    }

    /**
     * After a started delete, a history that still holds the post proves that nothing was deleted. That clears the write
     * marker and refunds this readback, so the next attempt decides afresh and may name why the post stays.
     */
    private ActionResult stillThere(Instant deadline) {
        return wire.canWait(deadline, MentorSlackWire.RETRY_DELAY)
                ? new ActionResult.Absent(MentorSlackWire.RETRY_DELAY, false)
                : new ActionResult.Cancelled(ActionStopReason.EXPIRED);
    }

    /** Slack holds no such message. For an old one that proves nothing, because Slack may only hide it. */
    private ActionResult absent(String notBefore) {
        var posted = SlackTs.toInstant(notBefore);
        if (posted == null || posted.plus(ABSENCE_PROVABLE).isBefore(clock.instant())) {
            return MentorSlackWire.unconfirmed();
        }
        return new ActionResult.Cancelled(ActionStopReason.ABSENT);
    }

    /**
     * An operator restores the key or resumes the workspace, and the same token reads again, so the wait spends no
     * attempt. Only the readback of a deleted question spends one. This attempt deleted nothing, so only the write
     * marker of an earlier delete stays. With it, no end of the wait reports the post as kept.
     */
    private ActionResult await(
            ActionAttempt attempt, RetractReason reason, Instant deadline, ActionStopReason atDeadline) {
        if (!wire.canWait(deadline, SILENCED_WAIT)) {
            return attempt.writeStarted() ? MentorSlackWire.unconfirmed() : new ActionResult.Cancelled(atDeadline);
        }
        return attempt.writeStarted() && reason == RetractReason.QUESTION_DELETED
                ? new ActionResult.Reread(SILENCED_WAIT)
                : new ActionResult.NotWritten(SILENCED_WAIT);
    }

    /** An erasure reaches Slack also while the workspace is not active; a deleted question waits for the resume. */
    private boolean waitsForResume(RetractReason reason, Route route) {
        return reason == RetractReason.QUESTION_DELETED && !workspaceActive.test(route.workspaceId());
    }

    /** A deleted question keeps a reply that is older than the limit; an erasure has no limit. */
    private boolean tooOld(RetractReason reason, String ts) {
        if (reason != RetractReason.QUESTION_DELETED) return false;
        var posted = SlackTs.toInstant(ts);
        return posted != null && posted.plus(DELETED_QUESTION_AGE_LIMIT).isBefore(clock.instant());
    }

    private static ActionResult kept(DeleteRefusal code) {
        return new ActionResult.Cancelled(ActionStopReason.REJECTED, code);
    }

    /**
     * Deletes the post. After a lost response the action tries again within its attempts: an erasure with a receipt
     * deletes at it again, and any other retraction reads back first. The age limit is asked again after the write fence.
     */
    private ActionResult delete(
            Route route,
            RetractReason reason,
            MentorSlackWire.Fence fence,
            SlackMessageService.BoundRoute bound,
            String ts) {
        try {
            // The age is asked last: the fence can wait for its lock and its proof, and nothing but the send follows.
            bound.delete(ts, () -> fence.getAsBoolean() && !tooOld(reason, ts));
            return new ActionResult.Done(ts);
        } catch (SlackSendException failure) {
            var code = failure.slackError();
            if (fence.contended) return new ActionResult.Defer(MentorSlackWire.RETRY_DELAY);
            if (fence.refusal != null) {
                return MentorSlackWire.refused(fence.attempt, fence.refusal, RETRACT_WAIT);
            }
            var deadline = fence.deadline();
            if (failure.isNotConnected() && waitsForResume(reason, route)) {
                return await(fence.attempt, reason, deadline, ActionStopReason.WORKSPACE_INACTIVE);
            }
            if ("not_admitted".equals(code)) {
                return tooOld(reason, ts) ? kept(DeleteRefusal.TOO_OLD) : new ActionResult.Abandoned();
            }
            if ("message_not_found".equals(code)) return absent(ts);
            if ("silent_mode_engaged".equals(code)) {
                return wire.canWait(deadline, SILENCED_WAIT)
                        ? new ActionResult.NotWritten(SILENCED_WAIT)
                        : new ActionResult.Cancelled(ActionStopReason.SILENCED);
            }
            // Slack did nothing, so the wait spends no attempt: an erasure may wait out many of them.
            if (failure.isRefusedForNow()) {
                Duration after = MentorSlackWire.waitAfter(failure);
                return wire.canWait(deadline, after)
                        ? new ActionResult.NotWritten(after)
                        : new ActionResult.Cancelled(ActionStopReason.EXPIRED);
            }
            if (failure.isOutcomeUnknown()) {
                if (!wire.canWait(deadline, MentorSlackWire.RETRY_DELAY)) {
                    return fence.admitted
                            ? MentorSlackWire.unconfirmed()
                            : new ActionResult.Cancelled(ActionStopReason.EXPIRED);
                }
                return fence.admitted
                        ? new ActionResult.Reread(MentorSlackWire.RETRY_DELAY)
                        : new ActionResult.Retry(MentorSlackWire.RETRY_DELAY);
            }
            // An ended connection is no answer of Slack.
            if (!failure.isNotConnected()) new SlackRefusal(code).recordFor(fence.attempt);
            return kept(DeleteRefusal.of(code));
        }
    }

    /**
     * Why a retraction deleted nothing, as the code its settlement records. All but the first three are Slack's own
     * error codes, in upper case.
     */
    private enum DeleteRefusal {
        TOO_OLD,
        NO_CONNECTION,
        CREDENTIAL_UNREADABLE,
        ACCOUNT_INACTIVE,
        CANT_DELETE_MESSAGE,
        CHANNEL_NOT_FOUND,
        COMPLIANCE_EXPORTS_PREVENT_DELETION,
        INVALID_AUTH,
        IS_ARCHIVED,
        MISSING_SCOPE,
        NOT_IN_CHANNEL,
        TOKEN_REVOKED,
        OTHER;

        static DeleteRefusal of(String slackError) {
            return Arrays.stream(values())
                    .filter(code -> code.name().toLowerCase(Locale.ROOT).equals(slackError))
                    .findFirst()
                    .orElse(OTHER);
        }
    }
}
