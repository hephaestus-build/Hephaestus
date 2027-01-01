package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

/**
 * What staff read of the comments of a feedback that rest on a result marked as incorrect. It never tells whether the
 * developer asked to remove one of them too ({@link MarkedComments}).
 */
public enum MarkedCommentState {
    /** A comment can still be on the work. */
    ON_WORK,
    /** Hephaestus took each of them back. */
    TAKEN_BACK
}
