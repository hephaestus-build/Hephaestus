package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * The kind of a shared thread. The gateway binds each composer tool to one kind, so a turn on a thread of one kind
 * never reaches a tool of another (ADR 0121 decisions 3 and 6).
 */
public enum PlaceKind {
    /** The shared thread of one pull or merge request. */
    WORK_PLACE,
    /** A thread in a shared Slack channel (ADR 0123). It has no tool that writes on the work. */
    CHANNEL_THREAD
}
