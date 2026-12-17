package de.tum.cit.aet.hephaestus.practices.feedback.dto;

/** The {@code copyState} of a {@link FeedbackCardDTO}. */
public enum FeedbackCardCopyState {
    NONE,
    STAGED,
    APPROVAL_REQUIRED,
    POSTING,
    READBACK_FAILED,
    POSTED,
    WITHDRAWN,
    DEADLINE_PASSED,
    WITHHELD
}
