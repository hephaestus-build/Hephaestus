package de.tum.cit.aet.hephaestus.mentoring.feedback.delivery;

import de.tum.cit.aet.hephaestus.actions.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import java.io.Serial;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * The provider writes of one send attempt. Each write starts inside the action's write fence, and the copies' fences
 * run in that fence's transaction: the action and the copies it writes start together, or neither starts. When the
 * action itself refuses, because its lease is gone or its first write would start after its deadline, the send abandons
 * the attempt and the outbox ends the action. When somebody changes the developer's place in the workspace at that
 * moment, the write tries again {@value #TRIES} times in all. Then nothing starts, and the send ends as a normal retry.
 */
final class FirstWrite {
    static final int TRIES = 5;
    private static final Duration PAUSE = Duration.ofMillis(100);

    private final ActionAttempt owner;
    private boolean started;
    private boolean refusedByAction;
    private boolean busy;

    FirstWrite(ActionAttempt owner) {
        this.owner = owner;
        started = owner.writeStarted();
    }

    /** Whether the write may start now. {@code copies} decides for the copies, before the action is locked. */
    boolean begin(BooleanSupplier copies) {
        for (int tries = 1; ; tries++) {
            try {
                return beginNow(copies);
            } catch (DeveloperBusy later) {
                if (tries == TRIES || !pause()) {
                    busy = true;
                    return false;
                }
            }
        }
    }

    private boolean beginNow(BooleanSupplier copies) {
        var refusedByCopies = new AtomicBoolean();
        if (owner.fence().beginWrite(() -> {
            boolean admitted = copies.getAsBoolean();
            // When the action refuses too, the refusal of the copies rolls back, so only a committed one counts.
            if (!admitted) TransactionCallbacks.afterCommit(() -> refusedByCopies.set(true));
            return admitted;
        })) {
            started = true;
            return true;
        }
        if (!refusedByCopies.get()) refusedByAction = true;
        return false;
    }

    /** Whether the pause ran to its end. An interrupted pause keeps the interrupt and ends the tries. */
    private static boolean pause() {
        try {
            Thread.sleep(PAUSE);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Whether a write of the action started, in this attempt or in an earlier one. */
    boolean started() {
        return started;
    }

    boolean refusedByAction() {
        return refusedByAction;
    }

    /** Whether a write did not start because somebody changed the developer's place in the workspace at every try. */
    boolean busy() {
        return busy;
    }

    /** Rolls the fence of a write back, so that the write leaves no trace and can start later. */
    static final class DeveloperBusy extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }
}
