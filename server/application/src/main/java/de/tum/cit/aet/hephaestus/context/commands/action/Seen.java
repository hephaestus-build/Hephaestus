package de.tum.cit.aet.hephaestus.context.commands.action;

/** What Hephaestus knows about an action's effect at the provider. {@link MessageRule} decides each change. */
enum Seen {
    /** No write reached the provider. */
    NOTHING,
    /** The provider confirmed the effect. */
    PRESENT,
    /** The provider confirmed the removal. */
    GONE,
    /** A write may have reached the provider, and nobody knows whether it did. */
    UNKNOWN;

    /** What an action that ended {@link ActionState#DONE} saw. */
    static Seen confirmed(Wanted wanted) {
        return wanted == Wanted.GONE ? GONE : PRESENT;
    }
}
