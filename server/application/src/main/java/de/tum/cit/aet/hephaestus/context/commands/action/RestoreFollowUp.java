package de.tum.cit.aet.hephaestus.context.commands.action;

/** Applies a restore check's data for an adapter's kind, in the settle transaction with the action locked. */
public interface RestoreFollowUp {
    /** The adapter's data from its provider read. */
    interface Data {}

    /**
     * Records what the check read and calls no provider. It runs only after the token-guarded update matches and
     * locks the action, before the adapter's ended hook.
     */
    void apply(ActionCheck check, Data data);
}
