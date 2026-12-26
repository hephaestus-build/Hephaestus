package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.AnswerText;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.EffectOwner;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectIntent;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.ObservationTarget;
import de.tum.cit.aet.hephaestus.mentor.spi.Proof;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.RestoreReadback;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The runtime's proof of a person's effects, for the transport that writes them (MENTOR-RUNTIME-CONTRACT § Effects,
 * § Wire-proof locking, § Terminal settlement by outbox id). It binds the effect's owner first, through a resolver that
 * names only ids, because row-level security hides the effect until then.
 *
 * <p>{@link #check} runs before the outbox locks the action, and takes the request, the effect and the
 * person's notice {@code FOR SHARE}, then the authority guards and the basis, in that order. It answers
 * {@code DEADLINE_PASSED} before any refusal that waits ({@code HELD}, {@code NOTICE_UNCONFIRMED},
 * {@code OBSERVATION_STALE}): the outbox clears the expiry of a post once its write began, so only this answer ends a
 * waiting post at its deadline. A retract keeps its expiry. The readers are the transport's own proof: the adapter
 * observes the asker in the DM before it asks, and this proof requires the asker among the proven readers.
 *
 * <p>{@link #settleAction} records the first outcome of an action and keeps it. A retention notice that ends undelivered
 * is re-armed in the same transaction while an answer waits for it.
 */
@Slf4j
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
public class MentorEffectProofs implements MentorEffectProof {
    private final MentorEffectRepository effects;
    private final MentorEffects writer;
    private final MentorAttemptRepository requests;
    private final AgentActions actions;
    private final OwnerScope owners;
    private final MentorAuthorization authorization;
    private final ObjectProvider<MentorEvidenceBasis> bases;
    private final Clock clock;
    private final TransactionTemplate reads;
    private final MentorCounts counts;

    MentorEffectProofs(
            MentorEffectRepository effects,
            MentorEffects writer,
            MentorAttemptRepository requests,
            AgentActions actions,
            OwnerScope owners,
            MentorAuthorization authorization,
            ObjectProvider<MentorEvidenceBasis> bases,
            Clock clock,
            PlatformTransactionManager transactions,
            MeterRegistry meters) {
        this.effects = effects;
        this.writer = writer;
        this.requests = requests;
        this.actions = actions;
        this.owners = owners;
        this.authorization = authorization;
        this.bases = bases;
        this.clock = clock;
        this.reads = new TransactionTemplate(transactions);
        this.reads.setReadOnly(true);
        this.counts = new MentorCounts(meters);
    }

    /** The claimed effect's route, kind and action lease, or empty when the effect has ended or is gone. */
    @Override
    public Optional<ObservationTarget> observationTarget(EffectRef claimed) {
        return Objects.requireNonNull(reads.execute(status -> {
            @Nullable EffectOwner owner = effects.ownerOf(claimed.effectId()).orElse(null);
            if (owner == null) return Optional.<ObservationTarget>empty();
            bind(owner);
            @Nullable
            MentorEffect effect =
                    effects.effectOf(claimed.effectId(), owner.getOwnerKind()).orElse(null);
            if (effect == null || effect.getOutcome() != null) return Optional.<ObservationTarget>empty();
            MentorEffect open = effect;
            @Nullable UUID action = open.getActionId();
            if (action == null) return Optional.<ObservationTarget>empty();
            return actions.leaseEpoch(open.getWorkspaceId(), action)
                    .map(lease -> new ObservationTarget(
                            claimed, route(open), open.getKind(), lease, open.getScopeReaderEpoch()));
        }));
    }

    @Override
    public Optional<RestoreReadback> restoreReadback(EffectRef ref) {
        return Objects.requireNonNull(reads.execute(status -> {
            @Nullable EffectOwner owner = effects.ownerOf(ref.effectId()).orElse(null);
            if (owner == null) return Optional.<RestoreReadback>empty();
            bind(owner);
            String ownerKind = owner.getOwnerKind();
            @Nullable
            MentorEffect effect = effects.effectOf(ref.effectId(), ownerKind).orElse(null);
            if (effect == null) return Optional.<RestoreReadback>empty();
            Route route = route(effect);
            if (effect.getKind() != EffectKind.RETRACT) {
                return Optional.of(new RestoreReadback(effect.getKind(), route, effect.getEffectKey(), null));
            }
            // A retract has its original's owner, so the same binding reads the original.
            return Optional.ofNullable(effect.getRetractsEffectId())
                    .flatMap(original -> effects.effectOf(original, ownerKind))
                    .map(original -> new RestoreReadback(
                            EffectKind.RETRACT, route, original.getEffectKey(), original.getOutcomeProviderRef()));
        }));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Proof check(EffectRef ref, ProviderObservation observed) {
        @Nullable EffectOwner owner = effects.ownerOf(ref.effectId()).orElse(null);
        if (owner == null) return refused(ProofRefusal.STOPPED);
        bind(owner);
        String ownerKind = owner.getOwnerKind();
        @Nullable
        MentorEffect fixed = effects.effectOf(ref.effectId(), ownerKind).orElse(null);
        if (fixed == null) return refused(ProofRefusal.STOPPED);
        if (fixed.getKind() == EffectKind.RETRACT) return checkRetract(ref, ownerKind, observed);
        // The lock order: the request, the effect, the notice, the authority, the basis. The outbox action comes last.
        @Nullable MentorRequest request = null;
        @Nullable UUID requestId = fixed.getRequestId();
        if (requestId != null) {
            if (!OwnerKind.PERSONAL.name().equals(ownerKind)) return refused(ProofRefusal.STOPPED);
            long account = Objects.requireNonNull(fixed.getAccountId());
            if (requests.shareRequest(account, requestId).isEmpty()) return refused(ProofRefusal.STOPPED);
            request = requests.requestOf(account, OwnerKind.PERSONAL, requestId).orElse(null);
            if (request == null) return refused(ProofRefusal.STOPPED);
        }
        @Nullable
        MentorEffect effect = effects.shareEffect(ref.effectId(), ownerKind).orElse(null);
        if (effect == null) return refused(ProofRefusal.STOPPED);
        if (effect.getOutcome() != null) {
            return refused(
                    "SUPPRESSED".equals(effect.getOutcomeReason()) ? ProofRefusal.SUPPRESSED : ProofRefusal.STOPPED);
        }
        Instant now = clock.instant();
        if (!now.isBefore(effect.getDeadline())) return refused(ProofRefusal.DEADLINE_PASSED);
        if (!observed.ref().equals(ref)
                || !observed.routeFingerprint().equals(effect.getRouteFingerprint())
                || observed.readerEpoch() != effect.getScopeReaderEpoch()) {
            return refused(ProofRefusal.OBSERVATION_MISMATCH);
        }
        if (!observed.provenReaders().contains(effect.getRouteNativeAskerId())) {
            return refused(ProofRefusal.READERS_UNPROVEN);
        }
        if (request != null) {
            @Nullable ProofRefusal fenced = fenced(effect, request);
            if (fenced != null) return refused(fenced);
        }
        @Nullable String notice = null;
        if (effect.getKind() == EffectKind.ANSWER) {
            long account = Objects.requireNonNull(effect.getAccountId());
            // The route holds the binding and DM that intake keyed the notice by.
            var binding = new Binding(effect.getWorkspaceId(), effect.getRouteConnectionId(), effect.getRouteTeamId());
            notice = effects.shareNotice(
                            account, MentorEffectKeys.noticeKey(account, binding, effect.getRouteChannelId()))
                    .orElse("ABSENT");
        }
        ScopeStamp stamp = stamp(effect);
        Audience audience = audience(effect);
        switch (authorization.recheck(stamp, audience)) {
            // An ended personal grant leaves the asker's authority, as at the commit. An answer that read under the
            // grant must fail the basis check below, not this one.
            case CURRENT, GRANT_ENDED -> {}
            case STALE -> {
                return refused(ProofRefusal.AUTHORIZATION_CHANGED);
            }
            case BUSY -> throw new CannotAcquireLockException("A writer holds a mentor authority guard");
        }
        if (observed.observedAt().plus(ProviderObservation.FRESH_FOR).isBefore(now)) {
            return refused(ProofRefusal.OBSERVATION_STALE);
        }
        RenderProjection render;
        if (effect.getKind() == EffectKind.ANSWER) {
            // An answer waits for the person's notice on the binding; a delivery that readback recovered counts.
            if (!"DELIVERED".equals(notice)) return refused(ProofRefusal.NOTICE_UNCONFIRMED);
            @Nullable UUID basis = effect.getBasisId();
            @Nullable MentorEvidenceBasis port = bases.getIfAvailable();
            if (basis == null || port == null || !port.isCurrent(new BasisRef(basis), audience, stamp, observed)) {
                return refused(ProofRefusal.BASIS_INVALID);
            }
            @Nullable
            AnswerText answer = effects.answerOf(
                            Objects.requireNonNull(effect.getAccountId()), Objects.requireNonNull(requestId))
                    .orElse(null);
            if (answer == null) {
                counts.increment(MentorCount.ANSWER_TEXT_MISSING);
                log.atError()
                        .addKeyValue("event.name", "mentor.effect.answer_missing")
                        .addKeyValue("mentor.effect.id", effect.getId())
                        .log("An answer effect has no committed answer text; it is refused and never rendered");
                return refused(ProofRefusal.BASIS_INVALID);
            }
            render = RenderProjection.Answer.of(answer.getId(), answer.getText(), false);
        } else {
            render = new RenderProjection.FixedText(effect.getKind());
        }
        return new Proof.Allowed(intent(ref, effect), render);
    }

    /**
     * A retract removes its original's post, so it is checked against the original, not against the asker or the
     * question, which may both be gone. It proves no readers, and it passes after a stop, a delete, an erasure or a
     * narrowed authority. It waits while the original is unsettled, because the post may still be written. It takes no
     * request lock: the effect's share lock holds off a delete of the request, which deletes the effect too.
     */
    private Proof checkRetract(EffectRef ref, String ownerKind, ProviderObservation observed) {
        @Nullable
        MentorEffect effect = effects.shareEffect(ref.effectId(), ownerKind).orElse(null);
        if (effect == null || effect.getOutcome() != null) return refused(ProofRefusal.STOPPED);
        Instant now = clock.instant();
        if (!now.isBefore(effect.getDeadline())) return refused(ProofRefusal.DEADLINE_PASSED);
        if (!observed.ref().equals(ref)
                || !observed.routeFingerprint().equals(effect.getRouteFingerprint())
                || observed.readerEpoch() != effect.getScopeReaderEpoch()) {
            return refused(ProofRefusal.OBSERVATION_MISMATCH);
        }
        // The original's outcome is written once, and its retract keeps it from being deleted, so it needs no lock.
        MentorEffect original = effects.effectOf(Objects.requireNonNull(effect.getRetractsEffectId()), ownerKind)
                .orElseThrow();
        if (original.getOutcome() == null) return refused(ProofRefusal.HELD);
        if (observed.observedAt().plus(ProviderObservation.FRESH_FOR).isBefore(now)) {
            return refused(ProofRefusal.OBSERVATION_STALE);
        }
        var render = new RenderProjection.Retract(
                new EffectRef(original.getId()),
                original.getEffectKey(),
                original.getOutcomeProviderRef(),
                Objects.requireNonNull(effect.getRetractReason()));
        return new Proof.Allowed(intent(ref, effect), render);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdAction(UUID actionId) {
        @Nullable EffectOwner owner = effects.ownerOfAction(actionId).orElse(null);
        if (owner == null) return;
        bind(owner);
        var _ = effects.lockByAction(actionId, owner.getOwnerKind());
    }

    /** Records the action's outcome on its effect, once: a repeat, also a conflicting one, keeps the first. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleAction(UUID actionId, EffectOutcome outcome) {
        @Nullable EffectOwner owner = effects.ownerOfAction(actionId).orElse(null);
        // The effect went with its owner, its request or its workspace; nothing is left to record.
        if (owner == null) return;
        bind(owner);
        String ownerKind = owner.getOwnerKind();
        @Nullable
        MentorEffect effect = effects.lockByAction(actionId, ownerKind).orElse(null);
        if (effect == null || effect.getOutcome() != null) return;
        int settled = switch (outcome) {
            case EffectOutcome.Delivered delivered ->
                effects.settle(effect.getId(), ownerKind, "DELIVERED", delivered.providerRef(), null);
            case EffectOutcome.Refused refusal ->
                effects.settle(effect.getId(), ownerKind, "REFUSED", null, code(refusal.reason()));
            case EffectOutcome.Unconfirmed _ -> effects.settle(effect.getId(), ownerKind, "UNCONFIRMED", null, null);
            case EffectOutcome.Expired _ -> effects.settle(effect.getId(), ownerKind, "EXPIRED", null, null);
            case EffectOutcome.FoundOnRestore found ->
                effects.settle(effect.getId(), ownerKind, "DELIVERED", found.postTs(), null);
        };
        if (settled == 1 && effect.getKind() == EffectKind.RETENTION_NOTICE && recoverable(outcome)) {
            var _ = writer.rearmNotice(effect);
        }
    }

    /**
     * Why the request no longer lets the effect go out, or null. A Stop, a delete, an unauthorized edit or a diverted
     * edit raises the delivery generation or settles the request. A receipt follows the request's state and generation,
     * never its version: an edit keeps it due, and a settled request suppresses it. Every other effect pins its version.
     */
    private static @Nullable ProofRefusal fenced(MentorEffect effect, MentorRequest request) {
        switch (request.getState()) {
            case STOPPED -> {
                return ProofRefusal.STOPPED;
            }
            case SUPERSEDED -> {
                return ProofRefusal.SUPERSEDED;
            }
            default -> {}
        }
        if (!Objects.equals(effect.getDeliveryGeneration(), request.getDeliveryGeneration())) {
            return ProofRefusal.STOPPED;
        }
        if (effect.getKind() == EffectKind.RECEIPT) {
            return request.getState().settled() ? ProofRefusal.SUPPRESSED : null;
        }
        return Objects.equals(effect.getRequestVersion(), request.getVersion()) ? null : ProofRefusal.VERSION_STALE;
    }

    private void bind(EffectOwner owner) {
        if (OwnerKind.TEAM.name().equals(owner.getOwnerKind())) {
            owners.ofTeamJob(owner.getWorkspaceId(), Objects.requireNonNull(owner.getTeamId()));
        } else {
            owners.ofJob(Objects.requireNonNull(owner.getAccountId()));
        }
    }

    /**
     * Whether a notice's end can pass by trying again: an unclear write, an expiry, or retries that a passing transport
     * error used up. Another refusal, such as changed authority, no web address or an unproven reader, would repeat;
     * the next question re-arms such a notice at intake with a fresh stamp.
     */
    private static boolean recoverable(EffectOutcome outcome) {
        return switch (outcome) {
            case EffectOutcome.Unconfirmed _, EffectOutcome.Expired _ -> true;
            case EffectOutcome.Refused refused -> MentorEffects.isRetriesExhausted(refused);
            case EffectOutcome.Delivered _, EffectOutcome.FoundOnRestore _ -> false;
        };
    }

    /** A refusal code fits the outcome's column. */
    private static String code(String reason) {
        return reason.length() <= 64 ? reason : reason.substring(0, 64);
    }

    private static Proof refused(ProofRefusal reason) {
        return new Proof.Refused(reason);
    }

    private static EffectIntent intent(EffectRef ref, MentorEffect effect) {
        @Nullable UUID request = effect.getRequestId();
        @Nullable UUID basis = effect.getBasisId();
        return new EffectIntent(
                ref,
                effect.getEffectKey(),
                effect.getKind(),
                request == null ? null : new RequestRef(request, Objects.requireNonNull(effect.getRequestVersion())),
                audience(effect),
                route(effect),
                stamp(effect),
                basis == null ? null : new BasisRef(basis),
                effect.getDeadline());
    }

    private static ScopeStamp stamp(MentorEffect effect) {
        return MentorAttempts.stamp(Objects.requireNonNull(effect.getAccountId()), effect);
    }

    static Route route(MentorEffect effect) {
        return new Route(
                effect.getTransport(),
                effect.getRouteTeamId(),
                effect.getRouteChannelId(),
                effect.getRouteOutboundParent(),
                effect.getRouteSourceTs(),
                effect.getWorkspaceId(),
                effect.getRouteConnectionId(),
                effect.getRouteLinkedAccountId(),
                effect.getRouteNativeAskerId());
    }

    private static Audience audience(MentorEffect effect) {
        return new Audience(
                effect.getAudienceTransport(),
                effect.getAudienceConnectionId(),
                effect.getAudienceContainerId(),
                effect.getAudienceThreadRoot());
    }
}
