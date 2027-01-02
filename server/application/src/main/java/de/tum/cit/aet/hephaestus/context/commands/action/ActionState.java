package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The lifecycle of one revision of an action. The trigger {@code guard_agent_action} refuses every transition that this
 * table does not list, and the CHECKs on {@code agent_action} tie the lease, the end time and the reason to the state.
 * Only a new revision takes an ended action back to {@link #ADMITTED} ({@link ActionRevisions#enqueueAgain}).
 */
public enum ActionState implements Lifecycle<ActionState> {
    /** Admitted, and waiting for its lane and its next attempt time. */
    ADMITTED,
    /** One executor holds the lease ({@code lease_epoch}, {@code leased_until}). */
    EXECUTING,
    /** The provider confirmed the effect. {@code readback_ref} names it when the provider gives a reference. */
    DONE,
    /** The effect may or may not exist, and no attempt will find out. A later look at the provider still can. */
    UNCERTAIN,
    /** The provider refused, or every attempt failed before a write could start. */
    FAILED,
    /** Nothing was written: it expired, was erased, or its owner withdrew it. */
    CANCELLED;

    private static final Map<ActionState, Set<ActionState>> LEGAL = Map.of(
            // A restore check ends an action that has not started: DONE when its effect exists, UNCERTAIN when no
            // provider can prove it. Withdrawing a reserved Slack repeat also leaves the first post uncertain.
            ADMITTED, Set.of(EXECUTING, CANCELLED, DONE, UNCERTAIN),
            // EXECUTING -> EXECUTING is a reclaim after the lease expired; it takes a new epoch.
            EXECUTING, Set.of(ADMITTED, EXECUTING, DONE, UNCERTAIN, FAILED, CANCELLED),
            // Only a look at the provider moves it, and only for a kind that keeps its payload until then.
            UNCERTAIN, Set.of(DONE, FAILED),
            DONE, Set.of(),
            FAILED, Set.of(),
            CANCELLED, Set.of());

    @Override
    public boolean canTransitionTo(ActionState next) {
        return Objects.requireNonNull(LEGAL.get(this)).contains(next);
    }
}
