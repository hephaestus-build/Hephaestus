package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The restore barrier's short transactions. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RestoreCheckStore {

    /** One claimed check, as {@link RestoreChecks} runs it. */
    record CheckClaim(
            UUID id,
            @Nullable Long workspaceId,
            ActionKind kind,
            String idempotencyKey,
            String deliveryKey,
            String payload,
            @Nullable String readbackRef,
            @Nullable String nativeRecipient,
            Instant barrierHeldSince,
            UUID token,
            int checks,
            boolean mayHaveWritten) {}

    private final AgentActionRepository actions;
    private final ActionKinds registry;
    private final RestoreBarrierRepository barrier;
    private final RestoreBarrier restore;
    private final ActionScope scope;

    /** Locks the lift the admin saw and records the actual marks. A failed audit rolls back the raise. */
    @Transactional
    public RestoreBarrier.Raised hold(Instant heldSince, Instant liftedAt, Consumer<RestoreBarrier.Raised> audit) {
        if (barrier.lockIfLifted(heldSince, liftedAt) != 1) throw new BarrierChanged();
        var raised = restore.raise();
        audit.accept(raised);
        return raised;
    }

    /** The hold and its audit commit together. The lift reads pending actions after the lock is acquired. */
    @Transactional
    public boolean confirm(Instant heldSince, Runnable audit) {
        // PostgreSQL would round a different timestamp to the microsecond of the active hold.
        if (!heldSince.equals(heldSince.truncatedTo(ChronoUnit.MICROS))) return false;
        if (barrier.lockForLift(heldSince) != 1 || barrier.lift() != 1) return false;
        audit.run();
        return true;
    }

    @Transactional(readOnly = true)
    public List<UUID> findSuppressible(int limit) {
        return barrier.findSuppressible(
                registry.names(RestoreTreatment.SUPPRESS).toArray(String[]::new), limit);
    }

    /** Ends one pending action that no provider can prove. Its owner's row ends in this transaction. */
    @Transactional
    public Optional<ActionStore.Settled> suppress(UUID id, ActionOwners owners) {
        return scope.forAction(id, () -> {
            actions.findRef(id, registry.names()).map(registry::ref).ifPresent(owners::hold);
            return ended(barrier.endUnproven(id, "SUPPRESSED", null, null), false, owners);
        });
    }

    /** Whether the barrier raised at {@code heldSince} still holds now. Not read-only: the read takes a row lock. */
    @Transactional
    public boolean holds(Instant heldSince) {
        return barrier.lockIfHolds(heldSince) == 1;
    }

    @Transactional(readOnly = true)
    public List<UUID> findStoppable(Instant heldSince, int limit) {
        var ids = new ArrayList<UUID>();
        var kinds = registry.names(RestoreTreatment.CHECK);
        scope.each(workspace -> {
            if (ids.size() < limit) ids.addAll(barrier.findStoppable(workspace, heldSince, kinds, limit - ids.size()));
        });
        return List.copyOf(ids);
    }

    @Transactional(readOnly = true)
    public long countPending(Instant heldSince) {
        long[] count = {0};
        scope.each(workspace -> count[0] += barrier.countPending(workspace, heldSince));
        return count[0];
    }

    record Marked(String kind, @Nullable String operation, String outcome) {}

    record MarkedSends(Marked what, long sends) {}

    /** How many actions of the organization the barrier marked. */
    @Transactional(readOnly = true)
    public List<MarkedSends> countMarked(Instant heldSince) {
        var sends = new TreeMap<Marked, Long>(Comparator.comparing(Marked::kind)
                .thenComparing(marked -> Objects.requireNonNullElse(marked.operation(), ""))
                .thenComparing(Marked::outcome));
        scope.each(workspace -> {
            for (var count : barrier.countMarked(workspace, heldSince))
                sends.merge(
                        new Marked(count.getKind(), count.getOperation(), count.getOutcome()),
                        count.getSends(),
                        Long::sum);
        });
        return sends.entrySet().stream()
                .map(entry -> new MarkedSends(entry.getKey(), entry.getValue()))
                .toList();
    }

    /** The barrier changed since the instance admin read it. */
    static final class BarrierChanged extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BarrierChanged() {
            super("The restore barrier changed", null, false, false);
        }
    }

    /**
     * Ends one pending check of the barrier raised at {@code heldSince} as unproven, for an instance admin who stops
     * the checks. It takes no check token, so a check that runs now records nothing. The row of the action's
     * owner ends in this transaction.
     *
     * @throws BarrierChanged if that barrier no longer holds; nothing ends then
     */
    @Transactional
    public Optional<ActionStore.Settled> stop(UUID id, Instant heldSince, ActionOwners owners) {
        return scope.forAction(id, () -> {
            actions.findRef(id, registry.names()).map(registry::ref).ifPresent(owners::hold);
            if (barrier.lockIfHolds(heldSince) != 1) throw new BarrierChanged();
            return ended(barrier.endUnproven(id, "UNPROVEN", null, RestoreChecks.STOPPED), false, owners);
        });
    }

    /** Records a completed target read for the barrier named by the check, in its settle transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordTargetRead(long workspaceId, String providerTarget, Instant barrierHeldSince) {
        scope.keep(workspaceId);
        barrier.recordTargetRead(workspaceId, providerTarget, barrierHeldSince);
    }

    @Transactional
    public List<CheckClaim> claim(int limit, Duration lease) {
        return barrier
                .claim(
                        limit,
                        lease.toSeconds(),
                        registry.names(RestoreTreatment.CHECK).toArray(String[]::new))
                .stream()
                .map(ticket -> scope.in(
                        ticket.getWorkspaceId(),
                        () -> barrier.checkClaim(ticket.getWorkspaceId(), ticket.getId(), ticket.getToken())
                                .orElseThrow()))
                .map(row -> new CheckClaim(
                        row.getId(),
                        row.getWorkspaceId(),
                        registry.of(row.getKind()),
                        row.getIdempotencyKey(),
                        row.getDeliveryKey(),
                        row.getPayload(),
                        row.getReadbackRef(),
                        row.getNativeRecipient(),
                        row.getBarrierHeldSince(),
                        row.getToken(),
                        row.getChecks(),
                        row.getMayHaveWritten()))
                .toList();
    }

    /**
     * Records what one check proved; empty unless it ended the action. A check whose lease moved on records nothing.
     * The row of the action's owner is locked first. The token-guarded update then locks the action, and the
     * follow-up and the end run under both locks.
     */
    @Transactional
    public Optional<ActionStore.Settled> settle(
            CheckClaim claim, CheckResult.Decision decision, Runnable followUp, ActionOwners owners) {
        return scope.in(claim.workspaceId(), () -> {
            owners.hold(new ActionRef(claim.id(), claim.workspaceId(), claim.kind(), claim.idempotencyKey()));
            ActionOwners finish = action -> {
                followUp.run();
                owners.ended(action);
            };
            return switch (decision) {
                case CheckResult.Found found ->
                    ended(barrier.found(claim.id(), claim.token(), found.readbackRef()), found.ownEffect(), finish);
                case CheckResult.Unprovable unprovable ->
                    ended(
                            barrier.endUnproven(claim.id(), "UNPROVEN", claim.token(), unprovable.reason()),
                            false,
                            finish);
                case CheckResult.Located located ->
                    continued(barrier.decided(claim.id(), claim.token(), "LOCATED"), followUp);
                case CheckResult.Absent absent ->
                    continued(barrier.decided(claim.id(), claim.token(), "ABSENT"), followUp);
                case CheckResult.Unknown unknown -> {
                    barrier.unknown(
                            claim.id(),
                            claim.token(),
                            RestoreChecks.backoff(claim.checks()).toSeconds());
                    yield Optional.empty();
                }
            };
        });
    }

    private static Optional<ActionStore.Settled> continued(int updated, Runnable followUp) {
        if (updated != 0) followUp.run();
        return Optional.empty();
    }

    private Optional<ActionStore.Settled> ended(
            Optional<AgentActionRepository.SettledRow> row, boolean foundDuringRestore, ActionOwners owners) {
        Optional<ActionStore.Settled> settled = row.map(found -> ActionStore.settled(found, registry));
        settled.flatMap(result -> result.ended(null, foundDuringRestore)).ifPresent(owners::ended);
        return settled;
    }
}
