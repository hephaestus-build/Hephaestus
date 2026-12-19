package de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto;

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
    UPDATED_LATER
}
