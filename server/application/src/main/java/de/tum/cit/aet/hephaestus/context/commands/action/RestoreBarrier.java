package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.context.commands.emergencystop.EmergencyStopService;
import de.tum.cit.aet.hephaestus.context.commands.silentmode.SilentModeService;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The restore barrier: after a restore, no action that the restore left live sends until its effect is checked
 * against its provider, or until it is suppressed. A restore cannot know whether such an effect reached the provider
 * after the backup's recovery point.
 *
 * <p>While the barrier is up, the executor claims nothing, {@code OutboundEgressGuard} refuses delivery writes, and
 * {@link RestoreChecks} checks each pending action. An instance admin can confirm when none is pending. Not gated on the runtime
 * role: the guard asks it wherever an adapter runs.
 */
@Component
@RequiredArgsConstructor
@WorkspaceAgnostic("The barrier holds the sends of the whole instance")
public class RestoreBarrier implements RestoreBarrierHistory, RestoreHold {

    /**
     * True while the barrier is down. An uncorrelated subquery of one row, so PostgreSQL tests it once per statement.
     */
    static final String DOWN =
            "(NOT EXISTS (SELECT 1 FROM restore_barrier WHERE held_since IS NOT NULL AND lifted_at IS NULL))";

    private final RestoreBarrierRepository barrier;
    private final EmergencyStopService emergencyStop;
    private final SilentModeService silentMode;
    private final ActionKinds kinds;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean heldForStart() {
        return barrier.heldForStart();
    }

    /** Whether a restore holds every send now. Read uncached, so that a raise stops the next write. */
    @Transactional(readOnly = true)
    @Override
    public boolean isUp() {
        return barrier.isUp();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> lastHeldSince() {
        return barrier.findBarrier().map(RestoreBarrierRepository.BarrierRow::getHeldSince);
    }

    public record Raised(Instant heldSince, int marked) {}

    /**
     * Only an active hold for the same recovery point can keep its check results. Different recoveries can
     * record the same completion time. The same transaction turns silent mode on
     * ({@link SilentModeService#turnOnAfterRestore}), also when the active hold stays. Only a new hold turns the emergency
     * stop on ({@link EmergencyStopService#turnOnAfterRestore}), so a restart does not undo the release of an admin.
     *
     * @return the new hold, or empty when the active one stays
     */
    @Transactional
    public Optional<Raised> raiseForRestore(Instant restorePoint) {
        var row = barrier.findBarrier().orElse(null);
        boolean stays = row != null
                && row.getHeldSince() != null
                && row.getLiftedAt() == null
                && restorePoint.equals(row.getRaisedForRestorePoint());
        Optional<Raised> raised = stays ? Optional.empty() : Optional.of(raiseAndMark(restorePoint));
        if (raised.isPresent()) emergencyStop.turnOnAfterRestore();
        silentMode.turnOnAfterRestore(raised.isPresent());
        return raised;
    }

    /**
     * Raises the barrier over every live action: each one waits for its check, or for the lift when it repeats
     * safely. A raise over a barrier that is up marks every live action again. An action under a live lease is marked
     * too: the lease rule cannot tell an attempt that runs now from a lease that the restore brought back. Its check
     * waits until the attempt releases the lease or the lease runs out.
     *
     * @return the barrier's time and the number of actions it marked
     */
    @Transactional
    public Raised raise() {
        return raiseAndMark(null);
    }

    private Raised raiseAndMark(@Nullable Instant raisedForRestorePoint) {
        Instant heldSince = barrier.raise(raisedForRestorePoint);
        return new Raised(heldSince, barrier.mark(heldSince, kinds.names().toArray(String[]::new)));
    }
}
