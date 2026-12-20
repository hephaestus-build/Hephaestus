package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.ObservationTarget;
import de.tum.cit.aet.hephaestus.mentor.spi.Proof;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What a post and a retraction share on the way to Slack: the runtime's proof before the provider work and again at the
 * write fence, and how a refusal, a contended lock or a failed read ends the attempt.
 */
final class MentorSlackWire {
    static final Duration RETRY_DELAY = Duration.ofSeconds(2);
    static final int READBACK_PAGES = 3;
    private static final int PROOF_TIMEOUT_SECONDS = 2;

    private final Clock clock;
    private final TransactionTemplate proofs;

    MentorSlackWire(Clock clock, PlatformTransactionManager transactions) {
        this.clock = clock;
        this.proofs = new TransactionTemplate(transactions);
        this.proofs.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.proofs.setTimeout(PROOF_TIMEOUT_SECONDS);
    }

    /** Runs {@code then} under the proof of the claimed effect, or ends the attempt as the proof says. */
    ActionResult proved(
            ActionAttempt attempt,
            MentorEffectProof proof,
            ObservationTarget target,
            ProviderObservation observed,
            Duration wait,
            Function<Proof.Allowed, ActionResult> then) {
        var ref = target.ref();
        Proof checked;
        try {
            checked = proofs.execute(status -> proof.check(ref, observed));
        } catch (PessimisticLockingFailureException contention) {
            return contention(attempt);
        }
        if (checked instanceof Proof.Refused refusal) return refused(attempt, refusal.reason(), wait);
        if (!(checked instanceof Proof.Allowed allowed)) return new ActionResult.Abandoned();
        var intent = allowed.intent();
        if (!intent.route().equals(target.route())
                || !intent.ref().equals(ref)
                || intent.kind() != target.kind()
                || !intent.key().equals(attempt.idempotencyKey())) {
            return refused(attempt, ProofRefusal.OBSERVATION_MISMATCH);
        }
        return then.apply(allowed);
    }

    Fence fence(
            ActionAttempt attempt, MentorEffectProof proof, ProviderObservation observation, Proof.Allowed allowed) {
        return new Fence(attempt, proof, observation, allowed);
    }

    /** A history that Slack did not give proves nothing: read it again while Slack may still give it, else give up. */
    ActionResult unreadable(ActionAttempt attempt, Instant deadline, SlackSendException failure) {
        Duration delay = retryDelay(failure);
        if (!passes(failure) || !canWait(deadline, delay)) return unconfirmed();
        return attempt.writeStarted() ? new ActionResult.Reread(delay) : new ActionResult.Retry(delay);
    }

    /**
     * Whether a failed Slack call can pass with time: a rate limit, or an error whose outcome Slack did not give. Slack
     * can also throttle in the body of an HTTP 200 response.
     */
    static boolean passes(SlackSendException failure) {
        var code = failure.slackError();
        return failure.isRateLimited()
                || failure.isOutcomeUnknown()
                || "ratelimited".equals(code)
                || "rate_limited".equals(code);
    }

    boolean canWait(Instant deadline, Duration delay) {
        return delay.compareTo(Duration.between(clock.instant(), deadline)) < 0;
    }

    static Duration retryDelay(SlackSendException failure) {
        return failure.isRateLimited()
                ? Duration.ofMillis(failure.retryAfterMillis()).plusMillis(999).truncatedTo(ChronoUnit.SECONDS)
                : RETRY_DELAY;
    }

    static ActionResult contention(ActionAttempt attempt) {
        return attempt.writeStarted() ? new ActionResult.Reread(RETRY_DELAY) : new ActionResult.Defer(RETRY_DELAY);
    }

    static ActionResult refused(ActionAttempt attempt, ProofRefusal reason) {
        return refused(attempt, reason, RETRY_DELAY);
    }

    static ActionResult refused(ActionAttempt attempt, ProofRefusal reason, Duration wait) {
        // These pass with time: the effect is released, the person's notice is delivered, or the next attempt reads
        // Slack again. The effect's deadline ends the wait.
        if (reason == ProofRefusal.HELD
                || reason == ProofRefusal.NOTICE_UNCONFIRMED
                || reason == ProofRefusal.OBSERVATION_STALE) {
            return attempt.writeStarted() ? new ActionResult.Reread(wait) : new ActionResult.Defer(wait);
        }
        if (attempt.writeStarted()) return unconfirmed();
        return new ActionResult.Cancelled(
                reason == ProofRefusal.DEADLINE_PASSED ? ActionStopReason.EXPIRED : ActionStopReason.WITHDRAWN, reason);
    }

    static ActionResult unconfirmed() {
        return new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
    }

    /** Why the proof at the write fence no longer allows the rendered post; empty when it is the same proof. */
    private static Optional<ProofRefusal> changed(Proof.Allowed rendered, Proof current) {
        if (current instanceof Proof.Refused denied) return Optional.of(denied.reason());
        if (current instanceof Proof.Allowed allowed
                && rendered.render() instanceof RenderProjection.Answer before
                && allowed.render() instanceof RenderProjection.Answer after
                && !before.textDigest().equals(after.textDigest())) {
            return Optional.of(ProofRefusal.VERSION_STALE);
        }
        return rendered.equals(current) ? Optional.empty() : Optional.of(ProofRefusal.AUTHORIZATION_CHANGED);
    }

    /** The send boundary of one write: the same proof again, then the durable write marker. */
    static final class Fence implements BooleanSupplier {
        final ActionAttempt attempt;
        private final MentorEffectProof proof;
        private final ProviderObservation observation;
        private final Proof.Allowed allowed;
        boolean admitted;
        boolean contended;

        @Nullable
        ProofRefusal refusal;

        private Fence(
                ActionAttempt attempt,
                MentorEffectProof proof,
                ProviderObservation observation,
                Proof.Allowed allowed) {
            this.attempt = attempt;
            this.proof = proof;
            this.observation = observation;
            this.allowed = allowed;
        }

        @Override
        public boolean getAsBoolean() {
            try {
                admitted = attempt.fence().beginWrite(() -> {
                    var changed = changed(allowed, proof.check(allowed.intent().ref(), observation));
                    changed.ifPresent(reason -> refusal = reason);
                    return changed.isEmpty();
                });
                return admitted;
            } catch (PessimisticLockingFailureException contention) {
                contended = true;
                return false;
            }
        }

        Instant deadline() {
            return allowed.intent().deadline();
        }
    }
}
