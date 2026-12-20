package de.tum.cit.aet.hephaestus.mentor.practices.feedback.delivery;

import de.tum.cit.aet.hephaestus.core.action.ActionAttempt;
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
    private boolean refusedByAction;

    FirstWrite(ActionAttempt owner) {
        this.owner = owner;
    }

    /** Whether the write may start now. {@code copies} decides for the copies, under the action lock. */
    boolean begin(BooleanSupplier copies) {
        var admitted = new AtomicReference<@Nullable Boolean>();
        if (owner.fence().beginWrite(() -> {
            boolean decision = copies.getAsBoolean();
            admitted.set(decision);
            return decision;
        })) return true;
        if (!Boolean.FALSE.equals(admitted.get())) refusedByAction = true;
        return false;
    }

    boolean refusedByAction() {
        return refusedByAction;
    }
}
