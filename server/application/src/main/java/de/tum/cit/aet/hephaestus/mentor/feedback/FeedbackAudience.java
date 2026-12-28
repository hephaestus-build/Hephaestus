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

    /**
     * Native SQL on feedback alias {@code f}, for a shared page of a reader of {@code :readableTeams}. Feedback of a
     * team's review also stays hidden while its review, or the review of one of its sources, is in {@code :endedReviews}.
     * The parameters come from {@code TeamContent}. A copy in a person's conversation is private, including its
     * existence and delivery time (ADR 0202 rule 2), so only the other two destinations are named.
     */
    public static final String READABLE = "(f.destination IN ('ON_WORK','PRACTICE_PAGE') AND CASE f.audience"
            + " WHEN 'OPEN' THEN true"
            + " WHEN 'TEAM' THEN f.audience_team_id = ANY(CAST(:readableTeams AS uuid[]))"
            + " AND NOT f.review_id = ANY(CAST(:endedReviews AS uuid[]))"
            + " AND NOT EXISTS (SELECT 1 FROM text_source team_source WHERE team_source.feedback_id = f.id"
            + " AND team_source.workspace_id = f.workspace_id"
            + " AND team_source.review_id = ANY(CAST(:endedReviews AS uuid[])))"
            + " ELSE false END)";
}
