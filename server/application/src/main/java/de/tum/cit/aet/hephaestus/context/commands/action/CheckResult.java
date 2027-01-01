package de.tum.cit.aet.hephaestus.context.commands.action;

import org.jspecify.annotations.Nullable;

/** What one restore check proved about the effect of an action. */
public sealed interface CheckResult {

    String UNREADABLE_CONTENT = "unreadable-content";

    /** The outcome to record for the action itself. */
    sealed interface Decision extends CheckResult {}

    /** A decision and the data its adapter applies through {@link RestoreFollowUp} in the settle. */
    record WithFollowUp(Decision decision, RestoreFollowUp.Data data) implements CheckResult {
        public WithFollowUp {
            // Unknown and Unprovable both come from an incomplete read, so they record nothing that it read.
            if (decision instanceof Unknown || decision instanceof Unprovable) {
                throw new IllegalArgumentException("An incomplete restore check cannot carry follow-up data");
            }
        }
    }

    /**
     * The effect exists. The action ends {@link ActionState#DONE}, and its adapter's {@code ended} hook runs.
     *
     * @param ownEffect whether the check proved this action's own effect, not only an earlier write that it reconciles
     */
    record Found(@Nullable String readbackRef, boolean ownEffect) implements Decision {
        public Found(@Nullable String readbackRef) {
            this(readbackRef, true);
        }
    }

    /**
     * The check located the target. The action is still live and can run after the barrier lifts.
     */
    record Located() implements Decision {}

    /**
     * A complete read proved that the effect does not exist, or the action has nothing left to write. After the barrier
     * lifts, the action runs as any live action does, so one at its last attempt can end unsent.
     */
    record Absent() implements Decision {}

    /** The effect cannot be proved. The action ends uncertain and records this reason code. */
    record Unprovable(String reason) implements Decision {}

    /** Nothing proved either way: the check runs again later and spends no attempt. A provider failure counts as this. */
    record Unknown() implements Decision {}
}
