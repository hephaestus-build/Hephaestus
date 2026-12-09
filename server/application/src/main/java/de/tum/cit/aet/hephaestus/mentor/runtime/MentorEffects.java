package de.tum.cit.aet.hephaestus.mentor.runtime;

import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectKeys.noticeKey;
import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectKeys.receiptKey;
import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectKeys.retractKey;
import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectKeys.route;
import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectKeys.source;
import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectKeys.sourceKey;
import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectKeys.terminalKey;
import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectKeys.unpromptedKey;

import de.tum.cit.aet.hephaestus.core.SlackMessageTime;
import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionRequest;
import de.tum.cit.aet.hephaestus.core.action.ActionState;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.LaneAction;
import de.tum.cit.aet.hephaestus.core.action.RestoreScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.Candidate;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.NewEffect;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.NewRetract;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.Receipt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository.OpenedRequest;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Writes a person's effect intents (MENTOR-RUNTIME-CONTRACT § Effects): intake's receipt and notice, the commit's one
 * terminal effect, the notices that the mentor sends a person on its own, and the retracts with which a person's erasure
 * removes the mentor's Slack posts (§ Retract → Erasure ports). Each intent is one {@code mentor_effect}
 * row and one {@link ActionKind#MENTOR_EFFECT} action, whose idempotency key is the effect key and whose payload is the
 * effect id. A replay finds the key taken and adds nothing. A Slack effect's key is its delivery key
 * (DELIVERY-KEY-INTERFACE § I-1), derived from the question's source key and never from a request id, so a question
 * that a recovery scan ingests again repeats no effect. An answer covers its source in the same transaction
 * ({@link ReplyCoverage}): a source that another post answers gets no second answer. It runs in its caller's transaction, after the caller's
 * owner and request locks. It locks no live outbox action, because the wire proof takes the action first: only
 * {@link #holdNotice} locks the ended action of a notice that is gone or ended, before intake captures authority.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorEffects {
    /** A receipt is posted only when the answer is still not committed by then. */
    static final Duration RECEIPT_DELAY = Duration.ofSeconds(10);

    /** The notice gates every later answer on the binding, so it outlives one question's deadline. */
    static final Duration NOTICE_DEADLINE = Duration.ofDays(1);

    /** A re-armed notice waits this long, so a notice that keeps ending unconfirmed is retried at most once a minute. */
    static final Duration REARM_DELAY = Duration.ofMinutes(1);

    static final int MAX_ATTEMPTS = 3;

    /** An erasure's retract has no age limit, and the erasure waits for it this long at most. */
    static final Duration ERASURE_DEADLINE = Duration.ofDays(7);

    static final String MARKER_PURPOSE = "mentor-effect-marker";

    /** A notice whose outcome is not {@code DELIVERED}, as {@link MentorEffectRepository#lockNotice} names it. */
    private static final String ENDED = "ENDED";

    /** The caller's key names one decision; it is bounded like the effect keys that it once was part of. */
    static final int MAX_UNPROMPTED_KEY = 96;

    /** The withdrawal reason of an erasure's unsent effect. */
    static final String WITHDRAWN = "WITHDRAWN";

    /** The withdrawal reason of an unsent answer whose source another post answers. */
    static final String ALREADY_ANSWERED = "ALREADY_ANSWERED";

    private final MentorEffectRepository effects;
    private final AgentActions actions;
    private final SystemSecrets secrets;
    private final MentorAuthorization authorization;
    private final ReplyCoverage coverage;
    private final ReplyCoverageRepository coverageRows;
    private final MeterRegistry meters;
    private final Clock clock;

    /**
     * A notice that the mentor sends a person on its own, in a Slack DM on the binding. {@code nativeUserId} is the
     * person's stored Slack user on that binding: the DM is addressed to the user, so the caller needs no network call.
     * {@code key} names the decision that sends it, so a retry of that decision writes nothing new.
     */
    record UnpromptedNotice(
            long account, Binding binding, String nativeUserId, String key, Instant occurredAt, Instant deadline) {
        UnpromptedNotice {
            if (key.isBlank() || key.length() > MAX_UNPROMPTED_KEY) {
                throw new IllegalArgumentException(
                        "An unprompted notice's key has 1 to " + MAX_UNPROMPTED_KEY + " characters");
            }
        }
    }

    /**
     * Locks the person's notice on the binding before intake captures authority, as the wire proof takes the notice
     * before the authority guard. After the capture, intake only inserts. Every answer on the binding waits for a
     * delivered notice, so a notice that failed, expired or stayed unconfirmed would hold them back for good: it is
     * deleted here, and the question writes a new one. Its ended action goes too, and so does one whose notice an
     * erasure deleted, because the new action takes the same key.
     *
     * @return whether the person has a notice on the binding that is delivered or still due
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdNotice(long account, Binding binding, String dm) {
        String key = noticeKey(account, binding, dm);
        Optional<String> state = effects.lockNotice(account, key);
        if (state.isPresent() && !ENDED.equals(state.get())) return true;
        // A notice that an erasure's retract still names stays until the erasure deletes both.
        if (state.isPresent() && effects.deleteEndedNotice(account, key) == 0) return true;
        actions.forgetEnded(binding.workspaceId(), List.of(key));
        return false;
    }

    /**
     * Re-arms a retention notice whose end can pass by trying again, in the outbox's end transaction, while an answer
     * on its binding waits for it: one not yet sent, or a question still being answered (MENTOR-RUNTIME-CONTRACT §
     * Effects, the B7 done-when). The notice and its ended action are replaced by a new notice under the same key, on
     * the same route, due after {@link #REARM_DELAY}, and every waiting answer then waits on it. The caller decides
     * which ends pass by trying again; another refusal waits for the next question, which re-arms the notice at intake
     * with a fresh stamp. With no answer waiting, the next question re-arms it too. A notice that an erasure's retract
     * names stays, and an erasure retracts a re-armed notice rather than withdrawing it, so a post that the earlier
     * notice may have made is still removed.
     *
     * @return whether a new notice was written
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean rearmNotice(MentorEffect ended) {
        long account = Objects.requireNonNull(ended.getAccountId());
        String key = ended.getEffectKey();
        if (!effects.answerWaits(account, ended.getRouteConnectionId())) return false;
        if (effects.deleteEndedNotice(account, key) == 0) return false;
        // The ended action is this transaction's own: the outbox ends it before it settles the effect.
        actions.forgetEnded(ended.getWorkspaceId(), List.of(key));
        var notice = new NewEffect(
                UUID.randomUUID(),
                account,
                ended.getWorkspaceId(),
                null,
                null,
                key,
                EffectKind.RETENTION_NOTICE.name(),
                ended.getAudienceTransport().name(),
                ended.getAudienceConnectionId(),
                ended.getAudienceContainerId(),
                ended.getAudienceThreadRoot(),
                ended.getTransport().name(),
                ended.getRouteTeamId(),
                ended.getRouteChannelId(),
                ended.getRouteOutboundParent(),
                ended.getRouteSourceTs(),
                ended.getRouteConnectionId(),
                ended.getRouteLinkedAccountId(),
                ended.getRouteNativeAskerId(),
                ended.getRouteFingerprint(),
                ended.getScopeAccountGeneration(),
                ended.getScopeReaderEpoch(),
                ended.getScopeConsentEpoch(),
                ended.getScopeAuthority(),
                ended.getScopeWorkspaceId(),
                ended.getScopeWorkspaceGeneration(),
                ended.getScopeBindingId(),
                ended.getScopeBindingGeneration(),
                ended.getScopeNativeActorId(),
                null,
                Instant.now().plus(NOTICE_DEADLINE),
                marker(key),
                null);
        // The re-armed notice stands for the same question, so a restore dates it by that question's time.
        Instant sourceTime =
                Objects.requireNonNullElse(SlackMessageTime.toInstant(ended.getRouteSourceTs()), Instant.EPOCH);
        return write(notice, noticeLane(account, ended.getRouteConnectionId()), REARM_DELAY, sourceTime);
    }

    /**
     * The intents of a question that intake opened: its receipt, due after {@link #RECEIPT_DELAY}, and the person's
     * notice on the binding when {@link #holdNotice} found none standing. The notice is the question's receipt, so
     * that question's receipt is written already suppressed: it keeps the route for the terminal effect and is never
     * sent. The account's owner row, locked first, serializes every intake of the person.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void opened(OpenedRequest request, Binding binding, String nativeAsker, String sourceTs, boolean noticed) {
        Route route = new Route(
                Transport.SLACK,
                binding.teamId(),
                request.container(),
                request.threadRoot(),
                sourceTs,
                binding.workspaceId(),
                binding.connectionId(),
                request.account(),
                nativeAsker);
        Draft draft = Draft.opened(request, route);
        Instant sourceTime = Objects.requireNonNullElse(SlackMessageTime.toInstant(sourceTs), Instant.EPOCH);
        String notice = noticeKey(request.account(), binding, request.container());
        boolean first = !noticed;
        if (first) {
            write(
                    draft.notice(notice, request.opened().plus(NOTICE_DEADLINE), marker(notice)),
                    noticeLane(request.account(), binding.connectionId()),
                    Duration.ZERO,
                    sourceTime);
        }
        String receiptKey = receiptKey(route);
        NewEffect receipt = draft.effect(receiptKey, EffectKind.RECEIPT, null, request.deadline(), marker(receiptKey));
        if (!first) {
            write(receipt, receipt.key(), RECEIPT_DELAY, sourceTime);
        } else if (effects.insert(receipt) == 1) {
            var _ = effects.suppress(receipt.id(), request.account());
        }
    }

    /**
     * The terminal effect of a settled question: an answer, the app pointer or the fixed failure, pinned to the version
     * and the delivery generation that the caller read under the request lock. A Stop, a delete and a superseded or
     * expired request write none: their fence already ends every unsent effect. It also suppresses the receipt when its
     * action has not started; one that runs is refused by the wire proof against the settled request.
     *
     * <p>The terminal effect is written only while the asker's authority holds, under the guards that its recheck
     * takes. The Slack disconnect takes the binding guard before it erases the outbox, so no action is written after
     * that erasure. An asker who lost their authority gets no post, as the wire proof would refuse it. A busy guard
     * fails the caller's transaction for a retry.
     *
     * <p>An answer covers its source first ({@link ReplyCoverage#cover}). A source that a post with another key already
     * answers gets no answer: the request ended {@code ALREADY_ANSWERED}, and the commit counts it. A failure line and
     * the app pointer cover nothing, so after a restore the question is answered again.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settled(MentorRequest request, MentorRequest.State state, @Nullable UUID basis) {
        @Nullable
        EffectKind kind = switch (state) {
            case ANSWERED -> EffectKind.ANSWER;
            case CONTINUED -> EffectKind.CONTINUATION;
            case FAILED -> EffectKind.TERMINAL_FAILURE;
            case OPEN, RUNNING, STOPPED, SUPERSEDED, EXPIRED -> null;
        };
        long account = Objects.requireNonNull(request.getAccountId());
        // Only an opened question has a receipt; the route lives there.
        @Nullable Receipt receipt = effects.receiptOf(account, request.getId()).orElse(null);
        if (kind == null || receipt == null) return;
        suppressUnsent(receipt, account);
        // An ended personal grant leaves the asker's authority: the default answer still goes to them.
        switch (authorization.recheck(request.scopeStamp(), request.audience())) {
            case CURRENT, GRANT_ENDED -> {}
            case STALE -> {
                return;
            }
            case BUSY -> throw new CannotAcquireLockException("A writer holds a mentor authority guard");
        }
        Route route = route(receipt);
        String key = terminalKey(kind, route);
        if (kind == EffectKind.ANSWER
                && coverage.cover(route.workspaceId(), key, List.of(source(request, route)))
                        instanceof ReplyCoverage.AlreadyAnswered) {
            countAlreadyAnswered("answer");
            return;
        }
        NewEffect terminal = Draft.settled(request, route).effect(key, kind, basis, request.getDeadline(), marker(key));
        Instant sourceTime =
                Objects.requireNonNullElse(SlackMessageTime.toInstant(receipt.getRouteSourceTs()), Instant.EPOCH);
        write(terminal, lane(account, receipt.getRouteConnection()), Duration.ZERO, sourceTime);
    }

    /**
     * Whether a post with another delivery key than the request's own answer already answers its source. It reads under
     * the request lock that the caller holds, which every coverage writer takes first, so the commit's
     * {@link ReplyCoverage#cover} sees the same row. A row with the request's own key is its own answer, which a commit
     * repeats as a retry.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean answeredElsewhere(MentorRequest request) {
        long account = Objects.requireNonNull(request.getAccountId());
        @Nullable Receipt receipt = effects.receiptOf(account, request.getId()).orElse(null);
        if (receipt == null) return false;
        Route route = route(receipt);
        return coverageRows
                .findKey(route.workspaceId(), sourceKey(route))
                .filter(key -> !key.equals(terminalKey(EffectKind.ANSWER, route)))
                .isPresent();
    }

    /**
     * A request that a restore found answered by a post: its unsent receipt is suppressed, and it gets no terminal
     * effect. The caller holds the request.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoredAnswered(long account, UUID request) {
        effects.receiptOf(account, request).ifPresent(receipt -> suppressUnsent(receipt, account));
        countAlreadyAnswered("restore");
    }

    /** How {@link #withdrawAnswer} left the answer with a key. */
    enum Withdrawal {
        /** No answer of the person has the key, or it ended without a post. */
        NONE,
        /** The answer was unsent; it now ends {@code Refused(ALREADY_ANSWERED)}. */
        WITHDRAWN,
        /** The answer's post is in Slack or may be: its write began, or it ended delivered or unconfirmed. */
        SENT
    }

    /**
     * Withdraws the person's answer with {@code key} while it is unsent, so a restore that found another post for its
     * source sends no second answer. It writes the withdrawal's outcome in the same statement, so the effect ends at once,
     * and it never locks the answer's outbox action: that action's wire proof refuses the ended effect and settles it
     * withdrawn. The caller holds the answer's request.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Withdrawal withdrawAnswer(long account, String key) {
        @Nullable Candidate answer = effects.answerOf(account, key).orElse(null);
        if (answer == null) return Withdrawal.NONE;
        @Nullable String outcome = answer.getOutcome();
        if (outcome != null) {
            return MentorEffect.Outcome.DELIVERED.name().equals(outcome)
                            || MentorEffect.Outcome.UNCONFIRMED.name().equals(outcome)
                    ? Withdrawal.SENT
                    : Withdrawal.NONE;
        }
        // As for an erasure's withdrawal: the update waits for a wire proof that holds the effect until its write
        // began.
        // An action that ran meanwhile may have posted, so the answer stays.
        if (!unsent(answer)) return Withdrawal.SENT;
        if (effects.withdraw(answer.getId(), OwnerKind.PERSONAL.name(), ALREADY_ANSWERED) == 1 && unsent(answer)) {
            return Withdrawal.WITHDRAWN;
        }
        var _ = effects.unwithdraw(answer.getId(), OwnerKind.PERSONAL.name(), ALREADY_ANSWERED);
        return Withdrawal.SENT;
    }

    private void suppressUnsent(Receipt receipt, long account) {
        if (receipt.getOutcome() == null
                && unsent(receipt.getActionId(), receipt.getWorkspaceId(), receipt.getEffectKey())) {
            var _ = effects.suppress(receipt.getId(), account);
        }
    }

    /** Counts a request that ended {@code ALREADY_ANSWERED}, once its transaction commits. */
    private void countAlreadyAnswered(String stage) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                meters.counter(MentorMetrics.ALREADY_ANSWERED, "stage", stage).increment();
            }
        });
    }

    /**
     * An unprompted notice that the caller's contact decision found eligible. The caller holds the person's write fence
     * and locks the account's owner row first, and reads the notice budget after that lock, so two senders serialize
     * and the budget counts this row from its commit. It captures the person's Slack authority now; when the capture is
     * refused, it writes nothing; a busy authority guard fails the caller's transaction for a retry. The DM is
     * addressed to the person's Slack user, so the route's channel is that user, and its source timestamp is the
     * admission time, the cutoff of the transport's readback.
     *
     * @return the new effect's id, or empty when the authority is refused or the key was already written
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> unprompted(UnpromptedNotice notice) {
        Binding binding = notice.binding();
        var audience = new Audience(Transport.SLACK, binding.connectionId(), notice.nativeUserId(), null);
        var actor = new VerifiedActor(notice.nativeUserId(), notice.account());
        var capture = authorization.captureSlack(actor, binding, audience);
        if (capture instanceof MentorAuthorization.Capture.Busy) {
            throw new CannotAcquireLockException("A writer holds a mentor authority guard");
        }
        @Nullable
        ScopeStamp stamp = capture.stamped()
                .filter(captured -> captured.accountId() == notice.account())
                .orElse(null);
        if (stamp == null) return Optional.empty();
        var route = new Route(
                Transport.SLACK,
                binding.teamId(),
                notice.nativeUserId(),
                null,
                slackTs(clock.instant()),
                binding.workspaceId(),
                binding.connectionId(),
                notice.account(),
                notice.nativeUserId());
        String key = unpromptedKey(notice);
        NewEffect effect = Draft.unprompted(notice.account(), route, audience, stamp)
                .notice(key, EffectKind.UNPROMPTED_NOTICE, notice.deadline(), marker(key));
        return write(effect, lane(notice.account(), binding.connectionId()), Duration.ZERO, notice.occurredAt())
                ? Optional.of(effect.id())
                : Optional.empty();
    }

    /**
     * Phase 1 of a person's erasure for their own effects, under the person's binding: a retract for each Slack effect
     * that was or may have been posted, and a withdrawal for each one that never left. A notice is never withdrawn: it
     * gets a retract whatever its outcome, since a re-armed notice may stand for an earlier post. Returns every erasure
     * retract of the person's own effects, the earlier ones too.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<RetractRef> retractPersonal(long account) {
        retract(effects.personalCandidates(account), OwnerKind.PERSONAL, account);
        return pairs(account, OwnerKind.PERSONAL);
    }

    /** The same for the questions that the person asked one team, under that team's binding. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<RetractRef> retractTeam(long account, UUID team, long workspace) {
        retract(effects.teamCandidates(account, team, workspace), OwnerKind.TEAM, account);
        return pairs(account, OwnerKind.TEAM);
    }

    /** The teams whose questions the person asked, read under the person's binding. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<MentorEffectRepository.MemberTeam> memberTeams(long account) {
        return effects.memberTeams(account);
    }

    /** The person's own erasure retracts, read under the person's binding. */
    @Transactional(readOnly = true)
    public List<MentorEffectRepository.PersonalRetract> personalErasureRetracts(long account) {
        return effects.personalErasureRetracts(account);
    }

    /** How each original's erasure retract stands, read by ids only, whoever owns it. */
    @Transactional(readOnly = true)
    public List<MentorEffectRepository.RetractState> retractStates(Collection<EffectRef> originals) {
        if (originals.isEmpty()) return List.of();
        return effects.retractStates(
                originals.stream().map(ref -> ref.effectId().toString()).collect(Collectors.joining(",")));
    }

    private void retract(List<Candidate> candidates, OwnerKind owner, long account) {
        Instant deadline = clock.instant().plus(ERASURE_DEADLINE);
        // A retract is dated when it is written, on the clock that a restore barrier is compared with. So one written
        // after a lifted barrier runs, and a restore that repeats it repeats a delete, which is harmless. A future
        // check() of a RETRACT must invert FOUND: the post being absent means the retract is done.
        Instant writtenAt = effects.databaseClock();
        for (Candidate original : candidates) {
            // A notice is never withdrawn: its key repeats, and a re-armed notice can stand for an earlier one that may
            // be in Slack under the same marker. Its retract waits until the notice settles, then removes the post.
            boolean notice = EffectKind.RETENTION_NOTICE.name().equals(original.getKind());
            if (original.getOutcome() == null && !notice && unsent(original)) {
                // The withdrawal waits for a wire proof that holds the original until its write began. An action that
                // ran meanwhile may have posted, so the original is removed instead of withdrawn.
                if (effects.withdraw(original.getId(), owner.name(), WITHDRAWN) == 1 && unsent(original)) continue;
                var _ = effects.unwithdraw(original.getId(), owner.name(), WITHDRAWN);
            }
            UUID id = UUID.randomUUID();
            String key = retractKey(original.getId());
            var retract = new NewRetract(
                    id, original.getId(), owner.name(), key, marker(key), deadline, RetractReason.ERASURE.name());
            if (effects.insertRetract(retract) == 1) {
                // Its own lane: the proof holds a retract while its original is unsettled. A retract keeps its key form
                // until the Slack transport keys it by its original's delivery key.
                enqueue(
                        id,
                        owner,
                        ActionRequest.keyedByIdempotency(
                                ActionKind.MENTOR_EFFECT,
                                original.getWorkspaceId(),
                                key,
                                key,
                                payload(id),
                                options(account, deadline, writtenAt)),
                        Duration.ZERO);
            }
        }
    }

    private boolean unsent(Candidate effect) {
        return unsent(effect.getActionId(), effect.getWorkspaceId(), effect.getEffectKey());
    }

    private List<RetractRef> pairs(long account, OwnerKind owner) {
        return effects.erasureRetracts(account, owner.name()).stream()
                .map(pair -> new RetractRef(new EffectRef(pair.getOriginal()), new EffectRef(pair.getRetract())))
                .toList();
    }

    /** A Slack message timestamp: seconds, a dot and six digits of microseconds. */
    static String slackTs(Instant at) {
        return at.getEpochSecond() + "."
                + String.valueOf(1_000_000 + at.getNano() / 1_000).substring(1);
    }

    /** HMAC-SHA256 of the key under the instance's key, so a restore derives the same marker and never a new one. */
    private String marker(String key) {
        return secrets.mac(MARKER_PURPOSE, key);
    }

    /** An action that is still waiting and has never run may be withdrawn; one that ran may have written. */
    private boolean unsent(@Nullable UUID action, long workspace, String key) {
        if (action == null) return true;
        @Nullable LaneAction lane = actions.byKeys(workspace, List.of(key)).get(key);
        return lane != null && lane.state() == ActionState.ADMITTED && lane.attempts() == 0 && !lane.rereading();
    }

    /**
     * Writes the row and its outbox action, or nothing when the key is taken. Whether it wrote the row. The effect key
     * is the action's idempotency key and its delivery key alike.
     */
    private boolean write(NewEffect effect, String lane, Duration delay, Instant sourceTime) {
        if (effects.insert(effect) != 1) return false;
        var options = options(effect.account(), effect.deadline(), sourceTime);
        enqueue(
                effect.id(),
                OwnerKind.PERSONAL,
                new ActionRequest(
                        ActionKind.MENTOR_EFFECT,
                        effect.workspace(),
                        lane,
                        effect.key(),
                        effect.key(),
                        payload(effect.id()),
                        options.subjectAccountId(),
                        options.maxAttempts(),
                        options.expiresAt(),
                        options.nativeRecipient(),
                        options.restoreScope()),
                delay);
        return true;
    }

    private static ActionRequest.Options options(long account, Instant deadline, Instant sourceTime) {
        return new ActionRequest.Options(
                account, MAX_ATTEMPTS, deadline, null, new RestoreScope.SourceTime(sourceTime));
    }

    private static JsonNode payload(UUID effect) {
        return JsonNodeFactory.instance.objectNode().put("effectId", effect.toString());
    }

    /** One {@link ActionKind#MENTOR_EFFECT} action for the effect, keyed by its key, and its id on the effect. */
    private void enqueue(UUID effect, OwnerKind owner, ActionRequest request, Duration delay) {
        String key = request.idempotencyKey();
        // Only a notice's key repeats, and holdNotice forgot its ended action. A live one fails the caller for a retry.
        UUID action = actions.enqueueNew(request, delay)
                .orElseThrow(() -> new IllegalStateException("The effect key " + key + " has a live action"));
        if (effects.attach(effect, owner.name(), action) != 1) {
            throw new IllegalStateException("The effect " + effect + " did not take its action");
        }
    }

    /**
     * The terminal effects and the unprompted notices of a person on a binding share one lane, so they are sent one at
     * a time, in the order of their action ids, which follows the write order only while the replicas' clocks agree. A
     * receipt has its own lane: its delay must not hold an answer back.
     */
    private static String lane(long account, long binding) {
        return "mentor-effect:" + binding + ":" + account;
    }

    /**
     * The retention notice has a lane of its own. An answer waits for the delivered notice through its proof, which
     * defers it. Ids made by two replicas' clocks can put an answer first in a shared lane, and an answer that waits
     * there would hold back the notice it waits for.
     */
    private static String noticeLane(long account, long binding) {
        return "mentor-notice:" + binding + ":" + account;
    }

    /** What every effect of one request repeats: its owner, audience, scope stamp, route and the pinned version. */
    private record Draft(
            long account,
            Route route,
            @Nullable UUID request,
            int version,
            long deliveryGeneration,
            String audienceTransport,
            @Nullable Long audienceConnection,
            String audienceContainer,
            @Nullable String audienceThreadRoot,
            long accountGeneration,
            long readerEpoch,
            long consentEpoch,
            String authority,
            @Nullable Long scopeWorkspace,
            @Nullable Long scopeWorkspaceGeneration,
            @Nullable Long scopeBinding,
            @Nullable Long scopeBindingGeneration,
            @Nullable String scopeNativeActor) {

        /** A new request is at version 1 and has never been fenced. */
        static Draft opened(OpenedRequest r, Route route) {
            return new Draft(
                    r.account(),
                    route,
                    r.id(),
                    1,
                    0L,
                    r.transport(),
                    r.connection(),
                    r.container(),
                    r.threadRoot(),
                    r.accountGeneration(),
                    r.readerEpoch(),
                    r.consentEpoch(),
                    r.authority(),
                    r.workspace(),
                    r.workspaceGeneration(),
                    r.binding(),
                    r.bindingGeneration(),
                    r.actor());
        }

        /** The request as the commit read it under its lock. */
        static Draft settled(MentorRequest r, Route route) {
            return new Draft(
                    Objects.requireNonNull(r.getAccountId()),
                    route,
                    r.getId(),
                    r.getVersion(),
                    r.getDeliveryGeneration(),
                    Objects.requireNonNull(r.getAudienceTransport()).name(),
                    r.getAudienceConnectionId(),
                    Objects.requireNonNull(r.getAudienceContainerId()),
                    r.getAudienceThreadRoot(),
                    Objects.requireNonNull(r.getScopeAccountGeneration()),
                    Objects.requireNonNull(r.getScopeReaderEpoch()),
                    Objects.requireNonNull(r.getScopeConsentEpoch()),
                    Objects.requireNonNull(r.getScopeAuthority()),
                    r.getScopeWorkspaceId(),
                    r.getScopeWorkspaceGeneration(),
                    r.getScopeBindingId(),
                    r.getScopeBindingGeneration(),
                    r.getScopeNativeActorId());
        }

        /** An unprompted notice: the person's audience and authority as captured now, and no request. */
        static Draft unprompted(long account, Route route, Audience audience, ScopeStamp stamp) {
            if (!(stamp.authority() instanceof AuthorityScope.Slack slack)) {
                throw new IllegalArgumentException("An unprompted notice has Slack authority");
            }
            return new Draft(
                    account,
                    route,
                    null,
                    0,
                    0L,
                    audience.transport().name(),
                    audience.connectionId(),
                    audience.containerId(),
                    audience.threadRoot(),
                    stamp.accountGeneration(),
                    stamp.readerEpoch(),
                    stamp.consentEpoch(),
                    "SLACK",
                    slack.workspaceId(),
                    null,
                    slack.bindingId(),
                    slack.bindingGeneration(),
                    slack.nativeActorId());
        }

        /** A notice is the person's: no request, version or delivery generation. */
        NewEffect notice(String key, Instant deadline, String marker) {
            return notice(key, EffectKind.RETENTION_NOTICE, deadline, marker);
        }

        NewEffect notice(String key, EffectKind kind, Instant deadline, String marker) {
            return build(key, kind, null, null, null, null, deadline, marker);
        }

        NewEffect effect(String key, EffectKind kind, @Nullable UUID basis, Instant deadline, String marker) {
            return build(key, kind, request, version, deliveryGeneration, basis, deadline, marker);
        }

        private NewEffect build(
                String key,
                EffectKind kind,
                @Nullable UUID requestId,
                @Nullable Integer requestVersion,
                @Nullable Long generation,
                @Nullable UUID basis,
                Instant deadline,
                String marker) {
            return new NewEffect(
                    UUID.randomUUID(),
                    account,
                    route.workspaceId(),
                    requestId,
                    requestVersion,
                    key,
                    kind.name(),
                    audienceTransport,
                    audienceConnection,
                    audienceContainer,
                    audienceThreadRoot,
                    route.transport().name(),
                    route.teamId(),
                    route.channelId(),
                    route.outboundParent(),
                    route.sourceTs(),
                    route.connectionId(),
                    route.linkedAccountId(),
                    route.nativeAskerId(),
                    route.fingerprint(),
                    accountGeneration,
                    readerEpoch,
                    consentEpoch,
                    authority,
                    scopeWorkspace,
                    scopeWorkspaceGeneration,
                    scopeBinding,
                    scopeBindingGeneration,
                    scopeNativeActor,
                    basis,
                    deadline,
                    marker,
                    generation);
        }
    }
}
