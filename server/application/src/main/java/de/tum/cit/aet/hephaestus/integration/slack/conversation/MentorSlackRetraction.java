package de.tum.cit.aet.hephaestus.integration.slack.conversation;

import de.tum.cit.aet.hephaestus.core.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.core.action.ActionResult;
import de.tum.cit.aet.hephaestus.core.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.core.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.ObservationTarget;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** Removes the post of an earlier mentor effect from its pinned Slack DM route, for a retraction effect. */
final class MentorSlackRetraction {
    private static final Duration DELETED_QUESTION_AGE_LIMIT = Duration.ofHours(24);
    // A retraction waits for its original to settle, for up to days, and nobody waits for it.
    private static final Duration RETRACT_WAIT = Duration.ofMinutes(1);
    private static final Duration SILENCED_WAIT = Duration.ofMinutes(5);

    private final Function<Route, Optional<SlackMessageService.BoundRoute>> bind;
    private final Clock clock;
    private final MentorSlackWire wire;

    MentorSlackRetraction(
            Function<Route, Optional<SlackMessageService.BoundRoute>> bind, Clock clock, MentorSlackWire wire) {
        this.bind = bind;
        this.clock = clock;
        this.wire = wire;
    }

    /**
     * Deletes the post that the original effect made on this route: at its receipt, or else where readback finds its
     * marker. It reads neither the asker nor the question, which may both be gone, and shows nobody anything, so it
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
            var ts = retract.originalProviderRef();
            if (ts != null && tooOld(retract.reason(), ts)) return kept(attempt, DeleteRefusal.TOO_OLD);
            Optional<SlackMessageService.BoundRoute> binding;
            try {
                binding = bind.apply(route);
            } catch (MissingCredentialKeyException missing) {
                // An operator restores the key, and the same token reads again.
                return waitFor(attempt, allowed.intent().deadline(), SILENCED_WAIT, ActionStopReason.NOT_CONFIGURED);
            }
            if (binding.isEmpty()) return kept(attempt, DeleteRefusal.NO_CONNECTION);
            var bound = binding.get();
            if (ts == null) {
                SlackMessageService.Matches found;
                try {
                    found = bound.readPost(retract.originalMarker(), MentorSlackWire.READBACK_PAGES);
                } catch (SlackSendException unavailable) {
                    return wire.unreadable(attempt, allowed.intent().deadline(), unavailable);
                }
                if (found.more() || found.ts().size() > 1) return MentorSlackWire.unconfirmed();
                if (found.ts().isEmpty()) return new ActionResult.Cancelled(ActionStopReason.ABSENT);
                ts = found.ts().getFirst();
                if (tooOld(retract.reason(), ts)) return kept(attempt, DeleteRefusal.TOO_OLD);
            }
            return delete(attempt, wire.fence(attempt, proof, observed, allowed), bound, ts);
        });
    }

    /** A deleted question keeps a reply that is older than the limit; an erasure has no limit. */
    private boolean tooOld(RetractReason reason, String ts) {
        if (reason != RetractReason.QUESTION_DELETED) return false;
        var posted = SlackTs.toInstant(ts);
        return posted == null || posted.plus(DELETED_QUESTION_AGE_LIMIT).isBefore(clock.instant());
    }

    /** The post stays. After a started delete it may also be gone, so no code can be claimed. */
    private static ActionResult kept(ActionAttempt attempt, DeleteRefusal code) {
        if (attempt.writeStarted()) return MentorSlackWire.unconfirmed();
        return new ActionResult.Cancelled(ActionStopReason.REJECTED, code);
    }

    /**
     * Deleting twice is harmless: Slack answers {@code message_not_found} the second time. A lost response is therefore
     * tried again within the action's attempts, and the last one leaves it unconfirmed.
     */
    private ActionResult delete(
            ActionAttempt attempt, MentorSlackWire.Fence fence, SlackMessageService.BoundRoute bound, String ts) {
        try {
            bound.delete(ts, fence);
            return new ActionResult.Done(ts);
        } catch (SlackSendException failure) {
            if (fence.contended) return MentorSlackWire.contention(attempt);
            if (fence.refusal != null) return MentorSlackWire.refused(attempt, fence.refusal, RETRACT_WAIT);
            var code = failure.slackError();
            var deadline = fence.deadline();
            if ("not_admitted".equals(code)) return new ActionResult.Abandoned();
            if ("message_not_found".equals(code)) return new ActionResult.Cancelled(ActionStopReason.ABSENT);
            if ("silent_mode_engaged".equals(code)) {
                return waitFor(attempt, deadline, SILENCED_WAIT, ActionStopReason.SILENCED);
            }
            boolean mayHaveWritten = attempt.writeStarted() || fence.admitted;
            if (failure.isRateLimited()) {
                Duration after = MentorSlackWire.retryDelay(failure);
                if (!wire.canWait(deadline, after)) return stop(attempt, ActionStopReason.EXPIRED);
                if (attempt.writeStarted()) return new ActionResult.Reread(after);
                return fence.admitted ? new ActionResult.Retry(after) : new ActionResult.Defer(after);
            }
            // Slack can also throttle without an HTTP 429.
            if (failure.isOutcomeUnknown() || "ratelimited".equals(code) || "rate_limited".equals(code)) {
                if (!wire.canWait(deadline, MentorSlackWire.RETRY_DELAY)) {
                    return mayHaveWritten
                            ? MentorSlackWire.unconfirmed()
                            : new ActionResult.Cancelled(ActionStopReason.EXPIRED);
                }
                return mayHaveWritten
                        ? new ActionResult.Reread(MentorSlackWire.RETRY_DELAY)
                        : new ActionResult.Retry(MentorSlackWire.RETRY_DELAY);
            }
            return new ActionResult.Cancelled(ActionStopReason.REJECTED, DeleteRefusal.of(code));
        }
    }

    /** Waits while the deadline allows, else ends for the reason the wait had. */
    private ActionResult waitFor(ActionAttempt attempt, Instant deadline, Duration wait, ActionStopReason ending) {
        if (!wire.canWait(deadline, wait)) return stop(attempt, ending);
        return attempt.writeStarted() ? new ActionResult.Reread(wait) : new ActionResult.Defer(wait);
    }

    private static ActionResult stop(ActionAttempt attempt, ActionStopReason reason) {
        return attempt.writeStarted() ? MentorSlackWire.unconfirmed() : new ActionResult.Cancelled(reason);
    }

    /**
     * Why a retraction deleted nothing, as the code its settlement records. All but the first two are Slack's own error
     * codes, in upper case.
     */
    private enum DeleteRefusal {
        TOO_OLD,
        NO_CONNECTION,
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
