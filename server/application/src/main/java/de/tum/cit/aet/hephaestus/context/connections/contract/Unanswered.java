package de.tum.cit.aet.hephaestus.context.connections.contract;

/**
 * Why a message to Hephaestus got no answer. The names are the values of {@code provider_event.unanswered}. An answer
 * that was written and then not sent has its reason at the action.
 */
public enum Unanswered {
    /* The message waited so long that an answer would surprise the person. */
    TOO_LATE,
    /* The message is about a version that is no longer the current one. */
    OLD_VERSION,
    /* The account of the writer is not linked, and the writer already knows how to link it. */
    NOT_LINKED,
    /* Hephaestus does not follow the place of the message or cannot open it. */
    NOT_AVAILABLE,
    /* The message was written before the current connection. */
    BEFORE_CONNECTION,
    /* The message is an insult. */
    INSULT,
    /* The tool gave no answer for so long that Hephaestus stopped trying to read the message. */
    TOOL_UNREACHABLE,
    /* Recovery paused conversations on this server. */
    RESTORE_HOLD,
    /* Mentoring is off for the organization. */
    OFF_FOR_ORGANIZATION,
    /* The workspace has turned off conversations of this kind. */
    OFF_FOR_WORKSPACE,
    /* The connection does not allow conversations of this kind. */
    OFF_FOR_CONNECTION
}
