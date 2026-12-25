package de.tum.cit.aet.hephaestus.mentor.feedback.dto;

/** The {@code copyState} of a {@link FeedbackCardDTO}. */
public enum FeedbackCardCopyState {
    NONE,
    STAGED,
    POSTING,
    READBACK_FAILED,
    POSTED,
    WITHDRAWN,
    DEADLINE_PASSED,
    WITHHELD,
    UPDATED_LATER,
    /** The person asked to remove the comment, and it can still be on the work. */
    REMOVAL_ASKED,
    /** The comment that the person asked to remove is gone, or a submitted review shows a notice in its place. */
    REMOVED
}
