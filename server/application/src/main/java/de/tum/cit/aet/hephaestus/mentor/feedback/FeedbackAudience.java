package de.tum.cit.aet.hephaestus.mentor.feedback;

/**
 * Who may read a piece of feedback, copied from its review when the row is inserted. A review never changes its
 * audience, and the database refuses a source that the readers of the feedback may not read, so the copy stays true.
 */
public enum FeedbackAudience {
    /**
     * The review limits no reader, so the destination decides who reads the feedback. Everyone who can read the work
     * also reads the feedback on it. The staff of the workspace do not read feedback with the destination {@code
     * CONVERSATION}.
     */
    OPEN,
    /** The members of the team whose review it is. */
    TEAM,
    /** No shared page: it is of a private review, or an earlier release let it rest on a review with fewer readers. */
    PRIVATE;

    /**
     * Native SQL on feedback alias {@code f}: it is neither of a team's review nor of a private one. It names the value
     * that may be read, so a value that a later release adds stays hidden until a reader names it.
     */
    public static final String SHOWN = "(f.audience = 'OPEN')";
}
