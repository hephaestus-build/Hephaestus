package de.tum.cit.aet.hephaestus.context.commands.action;

/** What an action wants at the provider. */
public enum Wanted {
    /** The effect is there: a post, an issue, a changed comment, a membership. */
    PRESENT,
    /** What Hephaestus wrote is no longer there. */
    GONE,
    /** Its owner withdrew it while an attempt ran that had not started its write. That write must not start. */
    NOT_SENT
}
