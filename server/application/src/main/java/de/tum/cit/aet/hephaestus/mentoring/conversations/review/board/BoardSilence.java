package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

/** Why a board got no feedback. The name is stored for operators: the board shows only the results of the review. */
public enum BoardSilence {
    /** The review has no Finding that still stands. */
    NOTHING_TO_SAY,
    /** An admin turned off the Workflow of each Finding after the review was asked for. */
    WORKFLOW_OFF,
    /** Not one Finding fits in what the model reads. */
    TOO_LARGE,
    /** The workspace, or the person who asked, no longer permits it. */
    NOT_ADMITTED,
    /** The shared session decided that nothing is said. */
    LEFT,
    TIMED_OUT
}
