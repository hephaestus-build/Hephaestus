package de.tum.cit.aet.hephaestus.core.action;

import org.jspecify.annotations.Nullable;

/** What one restore check proved about the effect of an action. */
public sealed interface CheckResult {

    /** The effect exists. The action ends {@link ActionState#DONE}, and its adapter's {@code ended} hook runs. */
    record Found(@Nullable String readbackRef) implements CheckResult {}

    /**
     * The target moved, and the check stored where it is now in its domain row, with no provider call. The action is not
     * done. After the barrier lifts, it runs as any live action does, so one at its last attempt can end unsent.
     */
    record Located() implements CheckResult {}

    /**
     * A complete read proved that the effect does not exist. After the barrier lifts, the action runs as any live action
     * does, so one at its last attempt can end unsent.
     */
    record Absent() implements CheckResult {}

    /** Nothing proved either way: the check runs again later and spends no attempt. Every exception counts as this. */
    record Unknown() implements CheckResult {}
}
