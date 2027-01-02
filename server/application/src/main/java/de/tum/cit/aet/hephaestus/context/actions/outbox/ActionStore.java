package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.persistence.TimeOrderedIds;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import java.io.Serial;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import tools.jackson.databind.ObjectMapper;

/**
 * The outbox's short transactions over the statements of {@link AgentActionRepository}, mapped to records. {@link
 * MessageRule} decides what an attempt's result or a lost lease means for its action.
 *
 * <p>The outbox runs the actions of every workspace and of the instance. Each adapter scopes its own work.
 */
@Component
@RequiredArgsConstructor
class ActionStore {

    /** What {@link #claim} hands to the executor. */
    record Claim(
            UUID id,
            @Nullable Long workspaceId,
            ActionKind kind,
            String idempotencyKey,
            String deliveryKey,
            String payload,
            int attempts,
            long epoch,
            boolean writeStarted,
            Seen seen,
            @Nullable String readbackRef,
            @Nullable String nativeRecipient) {

        ActionRef ref() {
            return new ActionRef(id, workspaceId, kind, idempotencyKey);
        }
    }

    /** The state an action moved to, with its reason once it ended. */
    record Settled(
            UUID id,
            @Nullable Long workspaceId,
            ActionKind kind,
            String idempotencyKey,
            Wanted wanted,
            ActionState state,
            @Nullable ActionStopReason reason,
            @Nullable String readbackRef) {

        /** The action as its adapter learns it, when it ended. */
        Optional<ActionEnded> ended() {
            return ended(null);
        }

        Optional<ActionEnded> ended(@Nullable String decisionCode) {
            return ended(decisionCode, false);
        }

        Optional<ActionEnded> ended(@Nullable String decisionCode, boolean foundDuringRestore) {
            ActionStopReason stop = reason;
            return stop == null
                    ? Optional.empty()
                    : Optional.of(new ActionEnded(
                            id,
                            workspaceId,
                            kind,
                            idempotencyKey,
                            wanted,
                            state,
                            stop,
                            readbackRef,
                            decisionCode,
                            foundDuringRestore));
        }
    }

    private final AgentActionRepository actions;
    private final ActionScope scope;
    private final ActionKinds registry;
    private final ObjectMapper mapper;

    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    void observeEvaluation(EvaluationObservations observer) {
        evaluation = observer;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseRecipient(long workspaceId, PersonIdentity recipient) {
        return actions.eraseRecipient(workspaceId, mapper.writeValueAsString(recipient));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseKinds(long workspaceId, Collection<ActionKind> kinds) {
        return kinds.isEmpty()
                ? 0
                : actions.eraseKinds(
                        workspaceId, kinds.stream().map(ActionKind::name).toList());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseWorkspace(long workspaceId) {
        return actions.eraseWorkspace(workspaceId);
    }

    /**
     * Adds the action in the caller's transaction, or returns the one already enqueued under its key.
     *
     * @throws IllegalStateException when the action under the key was withdrawn and its attempt has not ended: it will
     *     not send, so the caller must not take it for this request
     */
    @Transactional
    public UUID enqueue(ActionRequest request) {
        return scope.in(
                request.workspaceId(),
                () -> add(request, Duration.ZERO)
                        .or(() -> actions.findKeptByIdempotencyKey(request.idempotencyKey()))
                        .orElseThrow(
                                () -> new IllegalStateException(
                                        "Nothing was enqueued: an action under this key is being enqueued, or was withdrawn and still runs")));
    }

    /** Starts a new revision of the action that ended in one of {@code ended}, or adds it when its key is free. */
    @Transactional
    public Optional<UUID> insertOrReopen(ActionRequest request, Duration delay, Collection<ActionState> ended) {
        return scope.in(request.workspaceId(), () -> {
            var revision = new AgentActionRepository.Revision(
                    request.kind().name(),
                    request.laneKey(),
                    request.idempotencyKey(),
                    request.deliveryKey(),
                    mapper.writeValueAsString(request.payload()),
                    request.subjectAccountId(),
                    request.nativeRecipient() == null ? null : mapper.writeValueAsString(request.nativeRecipient()),
                    request.maxAttempts(),
                    request.expiresAt(),
                    delay.toSeconds(),
                    request.wanted().name());
            return actions.reopen(
                            request.workspaceId(),
                            request.restoreTime(),
                            request.restoreTarget(),
                            revision,
                            ended.stream().map(ActionState::name).toList())
                    .map(id -> {
                        queued(request, id);
                        return id;
                    })
                    .or(() -> add(request, delay));
        });
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockByKeys(long workspaceId, Collection<String> keys) {
        actions.lockByKeys(workspaceId, keys);
    }

    void lockLiveByKeyPrefix(long workspaceId, String prefix) {
        actions.lockKeyPrefixToWithdraw(workspaceId, prefix);
    }

    private Optional<UUID> add(ActionRequest request, Duration delay) {
        return actions.insertAdmitted(
                        TimeOrderedIds.next(),
                        request.workspaceId(),
                        request.kind().name(),
                        request.operation() == null ? null : request.operation().name(),
                        request.laneKey(),
                        request.idempotencyKey(),
                        request.deliveryKey(),
                        mapper.writeValueAsString(request.payload()),
                        request.subjectAccountId(),
                        request.nativeRecipient() == null ? null : mapper.writeValueAsString(request.nativeRecipient()),
                        request.maxAttempts(),
                        request.expiresAt(),
                        delay.toSeconds(),
                        request.restoreTime(),
                        request.restoreTarget(),
                        request.wanted().name())
                .map(id -> {
                    queued(request, id);
                    return id;
                });
    }

    private void queued(ActionRequest request, UUID id) {
        if (evaluation != null)
            evaluation.record(new EvaluationObservations.ActionQueued(
                    id,
                    request.kind().name(),
                    new EvaluationObservations.Authority(request.workspaceId(), request.subjectAccountId())));
    }

    /** Takes one admitted lane head now ({@link AgentActionRepository#claimById}). */
    @Transactional
    public Optional<Claim> claim(UUID id, Duration lease) {
        return scope.forAction(
                id,
                () -> actions.claimById(id, lease.toSeconds(), registry.names()).map(this::claim));
    }

    @Transactional(readOnly = true)
    public List<UUID> waiting(long workspaceId, Collection<String> keyPrefixes) {
        scope.keep(workspaceId);
        return actions.waitingWithKeyPrefixes(workspaceId, keyPrefixes.toArray(String[]::new));
    }

    /** {@link #claim(UUID, Duration)} for an action that may still wait for its next attempt. */
    @Transactional
    public Optional<Claim> claimNow(long workspaceId, UUID id, Duration lease) {
        return scope.in(workspaceId, () -> {
            actions.endWait(workspaceId, id);
            return actions.claimById(id, lease.toSeconds(), registry.names()).map(this::claim);
        });
    }

    @Transactional(readOnly = true)
    public Optional<Long> subjectAccount(long workspaceId, UUID id) {
        return actions.subjectAccount(workspaceId, id);
    }

    @Transactional(readOnly = true)
    public Optional<Long> newestSubjectInLane(long workspaceId, String laneKey) {
        return actions.newestSubjectInLane(workspaceId, laneKey);
    }

    @Transactional(readOnly = true)
    public boolean existsDoneInLane(long workspaceId, String laneKey, String keyPart) {
        return actions.existsDoneInLane(workspaceId, laneKey, keyPart);
    }

    @Transactional(readOnly = true)
    public Optional<Long> leaseEpoch(long workspaceId, UUID id) {
        return actions.leaseEpoch(workspaceId, id);
    }

    @Transactional(readOnly = true)
    public Map<String, LaneAction> byKeys(long workspaceId, Collection<String> keys) {
        if (keys.isEmpty()) return Map.of();
        var found = new HashMap<String, LaneAction>();
        for (var row : actions.findByKeys(workspaceId, keys)) found.put(row.getIdempotencyKey(), lane(row));
        return found;
    }

    /**
     * Adds the action already claimed by the caller, for an effect whose answer the caller waits for. Empty when the
     * key exists: that effect belongs to its first caller.
     *
     * <p>Its first statement takes the maintenance barrier for the transaction and reads no table, so a migration that
     * holds the outbox table cannot keep the refusal waiting. The insert then holds the same lock.
     *
     * @throws MaintenanceInProgressException while a database migration runs or waits ({@link MaintenanceBarrier})
     * @throws SendingHeldException while the restore barrier holds sends or the request requires a restore check
     */
    @Transactional
    public Optional<Claim> start(ActionRequest request, Duration lease) {
        if (!actions.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
        return scope.in(request.workspaceId(), () -> {
            if (actions.sendingHeld(request.workspaceId(), request.restoreTime(), request.restoreTarget()))
                throw new SendingHeldException();
            return actions.insertExecuting(
                            TimeOrderedIds.next(),
                            request.workspaceId(),
                            request.kind().name(),
                            request.operation() == null
                                    ? null
                                    : request.operation().name(),
                            request.laneKey(),
                            request.idempotencyKey(),
                            request.deliveryKey(),
                            mapper.writeValueAsString(request.payload()),
                            request.subjectAccountId(),
                            request.nativeRecipient() == null
                                    ? null
                                    : mapper.writeValueAsString(request.nativeRecipient()),
                            request.maxAttempts(),
                            request.expiresAt(),
                            lease.toSeconds(),
                            request.restoreTime(),
                            request.restoreTarget(),
                            request.wanted().name())
                    .map(row -> {
                        queued(request, row.getId());
                        return claim(row);
                    });
        });
    }

    /** Takes up to {@code limit} due lane heads under a new lease ({@link AgentActionRepository#claim}). */
    @Transactional
    public List<Claim> claim(int limit, Duration lease) {
        var leases = actions.claim(
                limit,
                lease.toSeconds(),
                registry.atMostOnce().toArray(String[]::new),
                registry.names().toArray(String[]::new));
        return leases.stream()
                .map(row -> scope.in(
                        row.getWorkspaceId(),
                        () -> claim(actions.leased(row.getWorkspaceId(), row.getId(), row.getEpoch())
                                .orElseThrow())))
                .toList();
    }

    /**
     * Commits on its own, also inside a caller's transaction: the fence must be durable before the provider call. The
     * domain answers first and keeps its rows locked, then the action is locked. The proof's own writes, such as the
     * fences of an effect's parts, commit with the action's start or not at all. A refusal commits only while the
     * attempt holds the action.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean beginWrite(
            Claim claim, Duration margin, BooleanSupplier sourceIsCurrent, BooleanSupplier additionalProof) {
        Optional<Boolean> begun = scope.in(claim.workspaceId(), () -> {
            boolean current = sourceIsCurrent.getAsBoolean();
            boolean admitted = current && additionalProof.getAsBoolean();
            var wanted = actions.lockForWrite(claim.id(), claim.workspaceId(), claim.epoch(), margin.toSeconds());
            if (wanted.isEmpty()) return Optional.empty();
            if (!current || Wanted.valueOf(wanted.get()) == Wanted.NOT_SENT) throw new SourceWithdrawn();
            if (!admitted) return Optional.of(false);
            return actions.beginWrite(claim.id(), claim.epoch(), margin.toSeconds()) == 1
                    ? Optional.of(true)
                    : Optional.empty();
        });
        // Not inside the scope: a visit has a transaction status of its own, and the commit here would then throw.
        if (begun.isEmpty()) TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return begun.orElse(false);
    }

    static final class SourceWithdrawn extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    /**
     * Records the attempt's result; empty when another claim took the action or an erasure deleted it. When the action
     * ends, its owner's row ends with it, in this transaction.
     */
    @Transactional
    public Optional<Settled> settle(Claim claim, ActionResult result, ActionOwners owners) {
        return scope.in(claim.workspaceId(), () -> {
            owners.hold(claim.ref());
            var row = actions.lockHeld(claim.id(), claim.epoch()).orElse(null);
            var step = row == null ? null : MessageRule.after(message(row, claim.writeStarted(), claim.seen()), result);
            if (step == null) return Optional.empty();
            String ref = result instanceof ActionResult.Done done ? done.readbackRef() : null;
            String decisionCode = result instanceof ActionResult.Cancelled cancelled && cancelled.decision() != null
                    ? cancelled.decision().name()
                    : null;
            return record(claim.id(), claim.epoch(), step, ref, decisionCode, owners);
        });
    }

    private MessageRule.Message message(AgentActionRepository.LiveRow row, boolean startedEarlier, Seen seen) {
        return new MessageRule.Message(
                registry.of(row.getKind()),
                Wanted.valueOf(row.getWanted()),
                row.getAttempts(),
                row.getMaxAttempts(),
                row.getWriteStarted(),
                startedEarlier,
                seen,
                row.getLeasedUntil(),
                row.getExpiresAt(),
                row.getCheckPending(),
                row.getRestored(),
                row.getNow());
    }

    private Optional<Settled> record(
            UUID id,
            long epoch,
            MessageRule.Step step,
            @Nullable String readbackRef,
            @Nullable String decisionCode,
            ActionOwners owners) {
        Optional<Settled> settled = (switch (step) {
                    case MessageRule.Step.End end ->
                        actions.end(
                                id,
                                epoch,
                                end.state().name(),
                                end.reason().name(),
                                end.seen().name(),
                                readbackRef);
                    case MessageRule.Step.Wait wait ->
                        actions.pause(
                                id,
                                epoch,
                                new AgentActionRepository.Pause(
                                        wait.after().toSeconds(),
                                        wait.keepsMark(),
                                        wait.counts(),
                                        wait.seen().name(),
                                        false,
                                        wait.movesStartBefore()));
                    case MessageRule.Step.Check check ->
                        actions.pause(
                                id,
                                epoch,
                                new AgentActionRepository.Pause(
                                        check.after().toSeconds(),
                                        check.keepsMark(),
                                        false,
                                        check.seen().name(),
                                        true,
                                        false));
                    case MessageRule.Step.Write _, MessageRule.Step.LookFirst _, MessageRule.Step.ReadFirst _ ->
                        Optional.<AgentActionRepository.SettledRow>empty();
                })
                .map(row -> settled(row, registry));
        settled.flatMap(ended -> ended.ended(decisionCode)).ifPresent(owners::ended);
        if (evaluation != null && settled.isPresent()) {
            Settled outcome = settled.get();
            if (outcome.state() == ActionState.CANCELLED && outcome.reason() != null)
                evaluation.record(new EvaluationObservations.Silence(outcome.workspaceId(), id, outcome.reason()));
            else TransactionCallbacks.afterCommit(evaluation::changed);
        }
        return settled;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holds(@Nullable Long workspaceId, UUID id, long epoch) {
        return scope.in(workspaceId, () -> actions.holds(workspaceId, id, epoch));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean writeStarted(long workspaceId, UUID id, long epoch) {
        return actions.writeStarted(workspaceId, id, epoch);
    }

    Optional<LaneAction> newestWithKeyPrefix(long workspaceId, String prefix) {
        return actions.newestWithKeyPrefix(workspaceId, prefix).map(this::lane);
    }

    Optional<LaneAction> newestOfAccount(long workspaceId, long account, ActionKind kind, String suffix) {
        return actions.newestOfAccount(workspaceId, account, kind.name(), suffix)
                .map(this::lane);
    }

    void lockName(long workspaceId, String name) {
        actions.lockName(workspaceId, name);
    }

    Optional<LaneAction> newestWithKeyPrefixExcept(
            long workspaceId, String prefix, String suffix, @Nullable Instant before) {
        return actions.newestWithKeyPrefixExcept(workspaceId, prefix, suffix, before)
                .map(this::lane);
    }

    void absorbAccount(long claimedAccountId, long unclaimedAccountId) {
        scope.each(_ -> actions.absorbAccount(claimedAccountId, unclaimedAccountId));
    }

    List<LaneAction> newestWithKeyPrefixes(long workspaceId, Collection<String> prefixes) {
        return actions
                .newestWithKeyPrefixes(workspaceId, prefixes.stream().distinct().toArray(String[]::new))
                .stream()
                .map(this::lane)
                .toList();
    }

    private LaneAction lane(AgentActionRepository.LaneRow row) {
        String reason = row.getStopReason();
        return new LaneAction(
                row.getId(),
                registry.of(row.getKind()),
                row.getIdempotencyKey(),
                ActionState.valueOf(row.getState()),
                row.getAttempts(),
                row.getRereading(),
                row.getNextAttemptAt(),
                reason == null ? null : ActionStopReason.valueOf(reason),
                row.getExpiresAt(),
                row.getCreatedAt(),
                row.getUpdatedAt(),
                Wanted.valueOf(row.getWanted()),
                row.getUnproven(),
                row.getEarlierWrite(),
                row.getReceipt());
    }

    Withdrawal withdraw(long workspaceId, String laneKey) {
        var live = actions.lockLaneToWithdraw(workspaceId, laneKey);
        return withdraw(workspaceId, live, actions.laneMayHaveWritten(workspaceId, laneKey));
    }

    Withdrawal withdrawWithKeyPrefix(long workspaceId, String prefix) {
        var live = actions.lockKeyPrefixToWithdraw(workspaceId, prefix);
        return withdraw(workspaceId, live, actions.keyPrefixMayHaveWritten(workspaceId, prefix));
    }

    private Withdrawal withdraw(
            long workspaceId, List<AgentActionRepository.WithdrawnRow> live, boolean mayHaveWritten) {
        if (!live.isEmpty())
            actions.withdraw(
                    workspaceId,
                    live.stream().map(AgentActionRepository.WithdrawnRow::getId).toList());
        if (mayHaveWritten) return Withdrawal.MAY_HAVE_BEEN_SENT;
        return live.stream().anyMatch(AgentActionRepository.WithdrawnRow::getExecuting)
                ? Withdrawal.WILL_STOP
                : Withdrawal.NOT_SENT;
    }

    @Transactional(readOnly = true)
    public Optional<LastAttempt> lastAttempt(ActionKind kind) {
        return actions.lastAttempt(kind.name())
                .map(row ->
                        new LastAttempt(ActionState.valueOf(row.getState()), row.getAt(), row.getWaitingForRetry()));
    }

    /** Up to {@code limit} actions that {@link #endStale} can end. */
    @Transactional(readOnly = true)
    public List<UUID> findStale(int limit) {
        return actions.findStale(
                registry.atMostOnce().toArray(String[]::new), registry.names().toArray(String[]::new), limit);
    }

    /**
     * Ends one action that can no longer run: it expired before it started or before a lost lease wrote anything, or
     * lost its lease for good. Its owner's row ends in this transaction, so a failing domain row holds back only its
     * own action.
     */
    @Transactional
    public Optional<Settled> endStale(UUID id, ActionOwners owners) {
        return scope.forAction(id, () -> endIfStale(id, owners));
    }

    private Optional<Settled> endIfStale(UUID id, ActionOwners owners) {
        actions.findRef(id, registry.names()).map(registry::ref).ifPresent(owners::hold);
        return actions.lockLive(id, registry.names())
                .flatMap(row -> MessageRule.due(message(row, row.getWriteStarted(), Seen.valueOf(row.getSeen())))
                                instanceof MessageRule.Step.End end
                        ? record(id, row.getEpoch(), end, null, null, owners)
                        : Optional.empty());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetEnded(long workspaceId, Collection<String> keys) {
        actions.deleteEndedByKeys(workspaceId, keys);
    }

    /**
     * Records what a look at the provider proved about an uncertain action, and tells its owner. Nothing sends it again:
     * without its effect it ends {@link ActionState#FAILED}.
     */
    @Transactional
    public Optional<Settled> prove(ActionRef action, CheckResult.Decision proof, ActionOwners owners) {
        long workspaceId = Objects.requireNonNull(action.workspaceId());
        scope.keep(workspaceId);
        owners.hold(action);
        var row = switch (proof) {
            case CheckResult.Found found ->
                actions.prove(
                        workspaceId,
                        action.id(),
                        ActionState.DONE.name(),
                        ActionStopReason.COMPLETED.name(),
                        found.readbackRef());
            case CheckResult.Absent _ ->
                actions.prove(
                        workspaceId, action.id(), ActionState.FAILED.name(), ActionStopReason.ABSENT.name(), null);
            case CheckResult.Located _, CheckResult.Unprovable _, CheckResult.Unknown _ ->
                Optional.<AgentActionRepository.SettledRow>empty();
        };
        Optional<Settled> settled = row.map(one -> settled(one, registry));
        settled.flatMap(Settled::ended).ifPresent(owners::ended);
        return settled;
    }

    /** Deletes what ended more than {@code retention} ago. */
    @Transactional
    public int deleteEnded(Duration retention) {
        int days = Math.toIntExact(retention.toDays());
        int[] removed = {0};
        scope.each(workspace -> {
            actions.clearUnprovenBefore(workspace, days);
            removed[0] += actions.deleteEndedBefore(workspace, days);
        });
        return removed[0];
    }

    static Settled settled(AgentActionRepository.SettledRow row, ActionKinds registry) {
        String reason = row.getStopReason();
        return new Settled(
                row.getId(),
                row.getWorkspaceId(),
                registry.of(row.getKind()),
                row.getIdempotencyKey(),
                Wanted.valueOf(row.getWanted()),
                ActionState.valueOf(row.getState()),
                reason == null ? null : ActionStopReason.valueOf(reason),
                row.getReadbackRef());
    }

    /** Whether the restore hold went off after the action was queued, so it held the action back. */
    @Transactional(readOnly = true)
    public boolean queuedBeforeRelease(UUID id) {
        return scope.forAction(id, () -> Optional.of(actions.queuedBeforeRelease(id)))
                .orElse(false);
    }

    private Claim claim(AgentActionRepository.ClaimRow row) {
        return new Claim(
                row.getId(),
                row.getWorkspaceId(),
                registry.of(row.getKind()),
                row.getIdempotencyKey(),
                row.getDeliveryKey(),
                row.getPayload(),
                row.getAttempts(),
                row.getEpoch(),
                row.getWriteStarted(),
                Seen.valueOf(row.getSeen()),
                row.getReadbackRef(),
                row.getNativeRecipient());
    }
}
