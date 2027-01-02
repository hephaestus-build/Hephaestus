package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

/** Whether a read of an item's discussions left notes out, and why. */
public enum UnstoredNotes {
    NONE,
    INTERNAL,
    REFUSED;

    /** A visible note that was not stored counts before a note that feedback readers may not see. */
    public static UnstoredNotes observed(boolean internal, boolean refused) {
        if (refused) return REFUSED;
        return internal ? INTERNAL : NONE;
    }
}
