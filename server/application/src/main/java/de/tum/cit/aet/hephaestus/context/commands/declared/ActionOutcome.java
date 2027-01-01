package de.tum.cit.aet.hephaestus.context.commands.declared;

/** What became of an action that a session proposed. */
public enum ActionOutcome {
    /** Saved, and not ended yet. */
    PENDING,
    /** The tool confirmed it, or a read of the tool found it. */
    CONFIRMED,
    /** The tool refused it. Nothing was written. */
    FAILED,
    /** A write may have reached the tool, and nobody could prove what it did. Nothing sends it again. */
    UNCERTAIN,
    /** Hephaestus sent nothing: the action was no longer allowed, wanted or timely when its turn came. */
    NOT_ATTEMPTED,
    /** Confirmed, and later taken away by the action that its declaration names for that. */
    REMOVED,
    /** Confirmed, and later undone by the action that its declaration names for that. */
    UNDONE;

    /** Whether the action has ended. */
    public boolean ended() {
        return this != PENDING;
    }
}
