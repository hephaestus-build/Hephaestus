package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.delivery.silentmode.SilentModeService;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The restore barrier: after a restore, no action that the restore left live sends until its effect is checked
 * against its provider, or until it is suppressed. A restore cannot know whether such an effect reached the provider
 * after the backup's recovery point.
 *
 * <p>While the barrier is up, the executor claims nothing, {@code OutboundEgressGuard} refuses delivery writes, and
 * {@link RestoreChecks} checks each pending action. The barrier lifts when none is pending. Not gated on the runtime
 * role: the guard asks it wherever an adapter runs.
 */
@Component
@RequiredArgsConstructor
@WorkspaceAgnostic("The barrier holds the sends of the whole instance")
public class RestoreBarrier implements RestoreBarrierHistory {

    /**
     * True while the barrier is down. An uncorrelated subquery of one row, so PostgreSQL tests it once per statement.
     */
    static final String DOWN =
            "(NOT EXISTS (SELECT 1 FROM restore_barrier WHERE held_since IS NOT NULL AND lifted_at IS NULL))";

    static final List<String> REPEAT = kinds(RestoreTreatment.REPEAT);
    static final List<String> CHECK = kinds(RestoreTreatment.CHECK);
    static final List<String> SUPPRESS = kinds(RestoreTreatment.SUPPRESS);

    private final RestoreBarrierRepository barrier;
    private final SilentModeService silentMode;

    /** Whether a restore holds every send now. Read uncached, so that a raise stops the next write. */
    @Transactional(readOnly = true)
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
     * ({@link SilentModeService#turnOnAfterRestore}), also when the active hold stays.
     *
     * @return the new hold, or empty when the active one stays
     */
    @Transactional
    public Optional<Raised> raiseForRestore(Instant restorePoint, List<ActionAdapter> adapters) {
        var row = barrier.findBarrier().orElse(null);
        boolean stays = row != null
                && row.getHeldSince() != null
                && row.getLiftedAt() == null
                && restorePoint.equals(row.getRaisedForRestorePoint());
        Optional<Raised> raised =
                stays ? Optional.empty() : Optional.of(raiseAndMark(ActionAdmission.of(adapters), restorePoint));
        silentMode.turnOnAfterRestore(raised.isPresent());
        return raised;
    }

    /**
     * Raises the barrier over every live action: each one waits for its check, or for the lift when its kind repeats
     * safely. A raise over a barrier that is up marks every live action again. An action under a live lease is marked
     * too: the lease rule cannot tell an attempt that runs now from a lease that the restore brought back. Its check
     * waits until the attempt releases the lease or the lease runs out.
     *
     * @return the barrier's time and the number of actions it marked
     */
    @Transactional
    public Raised raise(ActionAdmission admission) {
        return raiseAndMark(admission, null);
    }

    private Raised raiseAndMark(ActionAdmission admission, @Nullable Instant raisedForRestorePoint) {
        Instant heldSince = barrier.raise(raisedForRestorePoint);
        return new Raised(heldSince, barrier.mark(heldSince, REPEAT, admission.json()));
    }

    private static List<String> kinds(RestoreTreatment treatment) {
        return Arrays.stream(ActionKind.values())
                .filter(kind -> kind.restoreTreatment() == treatment)
                .map(ActionKind::name)
                .toList();
    }
}
