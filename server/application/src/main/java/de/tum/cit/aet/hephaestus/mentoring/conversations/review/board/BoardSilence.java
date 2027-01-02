package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

/** Why a board got no feedback. The name is stored for operators: the board shows only the results of the review. */
public enum BoardSilence {
    /** The review has no result that can still be read. */
    NOTHING_TO_SAY,
    /** No practice of the results may show its feedback on the work unasked. */
    NOT_ENABLED,
    /** Not one check fits in what the model reads. */
    TOO_LARGE,
    /** The workspace, or the person who asked, no longer permits it. */
    NOT_ADMITTED,
    /** The shared session decided that nothing is said. */
    LEFT,
    TIMED_OUT
}
