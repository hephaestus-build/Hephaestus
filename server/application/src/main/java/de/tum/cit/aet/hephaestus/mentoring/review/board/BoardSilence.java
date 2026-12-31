package de.tum.cit.aet.hephaestus.mentoring.review.board;

/** Why a board got no feedback. The name is stored for operators: the board shows only the results of the review. */
public enum BoardSilence {
    /** The review has no result that can still be read. */
    NOTHING_TO_SAY,
    /** No practice of the results may show its feedback on the work unasked. */
    NOT_ENABLED,
    /** Not one observation fits in what the model reads. */
    TOO_LARGE,
    /** The workspace, or the person who asked, no longer permits it. */
    NOT_ADMITTED,
    /** What the model read changed before its answer was stored. */
    SOURCES_CHANGED,
    ANSWER_INVALID,
    OUTPUT_LIMIT,
    BUDGET_REACHED,
    MODEL_UNAVAILABLE,
    MODEL_FAILED,
    TIMED_OUT
}
