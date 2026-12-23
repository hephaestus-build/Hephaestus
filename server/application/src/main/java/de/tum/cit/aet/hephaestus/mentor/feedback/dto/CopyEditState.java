package de.tum.cit.aet.hephaestus.mentor.feedback.dto;

/** How far an edit of a posted copy is that is not on each of its comments. */
public enum CopyEditState {
    /** The edit still runs, or waits for the provider. */
    RUNNING,
    /** The edit ended. Some comments show its words. The others can still show the earlier ones. */
    PARTIAL
}
