package de.tum.cit.aet.hephaestus.context.commands.action;

/** The domain rows that actions serve. A transaction holds the row of the domain before it locks the action. */
@FunctionalInterface
interface ActionOwners {
    /** Runs before the action is locked. */
    default void hold(ActionRef action) {}

    /** Runs in the transaction that ended the action. */
    void ended(ActionEnded ended);
}
