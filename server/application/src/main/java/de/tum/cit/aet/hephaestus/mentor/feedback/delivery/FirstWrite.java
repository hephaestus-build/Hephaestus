package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

/**
 * The provider writes of one send attempt. Each write starts inside the action's write fence, and the copies' fences
 * run in that fence's transaction: the action and the copies it writes start together, or neither starts. When the
 * action itself refuses, because its lease is gone or its first write would start after its deadline, the send abandons
 * the attempt and the outbox ends the action.
 */
final class FirstWrite {
    private final ActionAttempt owner;
    private boolean started;
    private boolean refusedByAction;

    FirstWrite(ActionAttempt owner) {
        this.owner = owner;
        started = owner.writeStarted();
    }

    /** Whether the write may start now. {@code copies} decides for the copies, under the action lock. */
    boolean begin(BooleanSupplier copies) {
        var admitted = new AtomicReference<@Nullable Boolean>();
        if (owner.fence().beginWrite(() -> {
            boolean decision = copies.getAsBoolean();
            admitted.set(decision);
            return decision;
        })) {
            started = true;
            return true;
        }
        if (!Boolean.FALSE.equals(admitted.get())) refusedByAction = true;
        return false;
    }

    /** Whether a write of the action started, in this attempt or in an earlier one. */
    boolean started() {
        return started;
    }

    boolean refusedByAction() {
        return refusedByAction;
    }
}
