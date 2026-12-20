package de.tum.cit.aet.hephaestus.delivery.action;

/**
 * What the restore barrier does with an action that was live when a restore engaged it. The effect of such an action may
 * have reached its provider after the backup's recovery point, so the restored row cannot say whether it exists.
 */
public enum RestoreTreatment {
    /**
     * The adapter reads the provider back by the action's marker ({@link ActionAdapter#check}) and writes nothing. A
     * found effect ends the action; an absent one runs after the barrier lifts.
     */
    CHECK,
    /** Repeating the effect is harmless: it sets a target to a state that the restored rows name. It runs after the lift. */
    REPEAT,
    /** No provider can prove the effect, so the action ends {@link ActionStopReason#RESTORE_UNPROVEN} and is listed. */
    SUPPRESS
}
