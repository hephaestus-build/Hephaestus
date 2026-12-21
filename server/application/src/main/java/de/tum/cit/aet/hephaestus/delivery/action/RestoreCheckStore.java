package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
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
            int checks) {}

    private final RestoreBarrierRepository barrier;
    private final RestoreBarrier restore;

    /** Locks the lift the admin saw. A failed audit or a different count at the raise rolls back both writes. */
    @Transactional
    public RestoreBarrier.Raised hold(
            Instant heldSince, Instant liftedAt, ActionAdmission admission, IntConsumer audit) {
        if (barrier.lockIfLifted(heldSince, liftedAt) != 1) throw new BarrierChanged();
        int live = barrier.countLive();
        audit.accept(live);
        var raised = restore.raise(admission);
        // A send can finish or enter the outbox between the count and the mark.
        if (raised.marked() != live) throw new BarrierChanged();
        return raised;
    }

    /** Lifts the barrier when nothing is pending; true when this call lifted it. */
    @Transactional
    public boolean lift() {
        barrier.lockForLift();
        return barrier.lift() == 1;
    }

    @Transactional(readOnly = true)
    public List<UUID> findSuppressible(int limit) {
        return barrier.findSuppressible(RestoreBarrier.SUPPRESS, limit);
    }

    /** Ends one pending action that no provider can prove. {@code onEnd} runs in this transaction. */
    @Transactional
    public Optional<ActionStore.Settled> suppress(UUID id, Consumer<ActionEnded> onEnd) {
        return ended(barrier.endUnproven(id, "SUPPRESSED", null, null), false, onEnd);
    }

    /** Whether the barrier raised at {@code heldSince} still holds now. Not read-only: the read takes a row lock. */
    @Transactional
    public boolean holds(Instant heldSince) {
        return barrier.lockIfHolds(heldSince) == 1;
    }

    @Transactional(readOnly = true)
    public List<UUID> findPendingChecks(Instant heldSince) {
        return barrier.findPendingChecks(heldSince, RestoreBarrier.CHECK);
    }

    @Transactional(readOnly = true)
    public long countPending(Instant heldSince) {
        return barrier.countPending(heldSince);
    }

    /** The barrier or its sends changed during an instance admin's request. */
    static final class BarrierChanged extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BarrierChanged() {
            super("The restore barrier changed", null, false, false);
        }
    }

    /**
     * Ends one pending check of the barrier raised at {@code heldSince} as unproven, for an instance admin who stops
     * the checks. It takes no check token, so a check that runs now records nothing. {@code onEnd} runs in this
     * transaction.
     *
     * @throws BarrierChanged if that barrier no longer holds; nothing ends then
     */
    @Transactional
    public Optional<ActionStore.Settled> stop(UUID id, Instant heldSince, Consumer<ActionEnded> onEnd) {
        if (barrier.lockIfHolds(heldSince) != 1) throw new BarrierChanged();
        return ended(barrier.endUnproven(id, "UNPROVEN", null, RestoreChecks.STOPPED), false, onEnd);
    }

    /** Records a completed target read for the barrier named by the check, in its settle transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordTargetRead(long workspaceId, String providerTarget, Instant barrierHeldSince) {
        barrier.recordTargetRead(workspaceId, providerTarget, barrierHeldSince);
    }

    @Transactional
    public List<CheckClaim> claim(int limit, Duration lease, ActionAdmission admission) {
        return barrier.claim(limit, lease.toSeconds(), RestoreBarrier.CHECK, admission.json()).stream()
                .map(row -> new CheckClaim(
                        row.getId(),
                        row.getWorkspaceId(),
                        ActionKind.valueOf(row.getKind()),
                        row.getIdempotencyKey(),
                        row.getDeliveryKey(),
                        row.getPayload(),
                        row.getReadbackRef(),
                        row.getNativeRecipient(),
                        row.getBarrierHeldSince(),
                        row.getToken(),
                        row.getChecks()))
                .toList();
    }

    /**
     * Records what one check proved; empty unless it ended the action. A check whose lease moved on records nothing.
     * The token-guarded update locks the action. The follow-up and the end hook run under that lock.
     */
    @Transactional
    public Optional<ActionStore.Settled> settle(
            CheckClaim claim, CheckResult.Decision decision, Runnable followUp, Consumer<ActionEnded> onEnd) {
        Consumer<ActionEnded> finish = action -> {
            followUp.run();
            onEnd.accept(action);
        };
        return switch (decision) {
            case CheckResult.Found found ->
                ended(barrier.found(claim.id(), claim.token(), found.readbackRef()), found.ownEffect(), finish);
            case CheckResult.Unprovable unprovable ->
                ended(barrier.endUnproven(claim.id(), "UNPROVEN", claim.token(), unprovable.reason()), false, finish);
            case CheckResult.Located located ->
                continued(barrier.decided(claim.id(), claim.token(), "LOCATED"), followUp);
            case CheckResult.Absent absent -> continued(barrier.decided(claim.id(), claim.token(), "ABSENT"), followUp);
            case CheckResult.Unknown unknown -> {
                barrier.unknown(
                        claim.id(),
                        claim.token(),
                        RestoreChecks.backoff(claim.checks()).toSeconds());
                yield Optional.empty();
            }
        };
    }

    private static Optional<ActionStore.Settled> continued(int updated, Runnable followUp) {
        if (updated != 0) followUp.run();
        return Optional.empty();
    }

    private static Optional<ActionStore.Settled> ended(
            Optional<AgentActionRepository.SettledRow> row, boolean foundDuringRestore, Consumer<ActionEnded> onEnd) {
        Optional<ActionStore.Settled> settled = row.map(ActionStore::settled);
        settled.flatMap(result -> result.ended(null, foundDuringRestore)).ifPresent(onEnd);
        return settled;
    }
}
