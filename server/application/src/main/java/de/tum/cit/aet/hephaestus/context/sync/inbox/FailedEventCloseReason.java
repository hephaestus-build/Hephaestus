package de.tum.cit.aet.hephaestus.context.sync.inbox;

/** Why nobody replays a failed event. The database lists the same names. */
public enum FailedEventCloseReason {
    /** A later sync or a person already did what the event asked for. */
    HANDLED,
    /** The work changed since then, so the event is no longer true. */
    OUTDATED,
    /** The workspace does not need the event. */
    NOT_NEEDED
}
