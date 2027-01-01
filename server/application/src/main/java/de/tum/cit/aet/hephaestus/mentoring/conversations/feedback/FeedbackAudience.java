package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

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
    /** No shared page: an earlier release let it rest on a review with fewer readers. */
    PRIVATE;

    /**
     * Native SQL on feedback alias {@code f}: a shared page may show it. It names the value
     * that may be read, so a value that a later release adds stays hidden until a reader names it.
     */
    public static final String SHOWN = "(f.audience = 'OPEN')";

    /**
     * Native SQL on feedback alias {@code f}, for a shared page. A copy in a person's conversation is private, including
     * its existence and delivery time (ADR 0202 rule 2), so only the other two destinations are named.
     */
    public static final String READABLE = "(f.destination IN ('ON_WORK','PRACTICE_PAGE') AND " + SHOWN + ")";
}
