package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

/** How far an edit of a posted copy is that is not on each of its comments. */
public enum CopyEditState {
    /** The edit still runs, or waits for the provider. */
    RUNNING,
    /** The edit ended, and Hephaestus did not confirm it on each comment. Some can still show the earlier words. */
    PARTIAL
}
