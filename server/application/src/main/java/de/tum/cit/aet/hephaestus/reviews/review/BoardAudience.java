package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import org.springframework.modulith.NamedInterface;

/**
 * The spelling of "not the content of a board review ({@link BoardReviews})" for the routes, jobs and exports that read
 * the tables of Reviews (ADR 0167 decision 3). Only the routes of the editor host show that content, to a member who
 * opens the board. The database refuses a board review to {@code feedback}, so a feedback read needs no rule about boards.
 *
 * <p>Shared feedback reads also exclude private conversations before selecting or counting pieces. The fragments are
 * constants, so a {@code @Query} can concatenate them. A correlated subquery has to name the row it guards, so
 * {@link #RESULT} reads result alias {@code r}; a statement with another alias renames it. The correlated {@code NOT EXISTS} reads one review by its key;
 * {@code review_id NOT IN (SELECT ...)} would scan every review, which has no index on its audience.
 */
@NamedInterface(name = "review", propagate = false)
public final class BoardAudience {

    /** Native SQL on review alias {@code q}. */
    public static final String REVIEW_Q = "q.audience IS DISTINCT FROM 'BOARD'";

    /** As {@link #REVIEW_Q}, on review alias {@code r}. */
    public static final String REVIEW_R = "r.audience IS DISTINCT FROM 'BOARD'";

    /** As {@link #REVIEW_Q}, on review alias {@code v}. */
    public static final String REVIEW_V = "v.audience IS DISTINCT FROM 'BOARD'";

    /** As {@link #REVIEW_Q}, on review alias {@code rv}. */
    public static final String REVIEW_RV = "rv.audience IS DISTINCT FROM 'BOARD'";

    /** Native SQL on review alias {@code q}: the review is {@code HIDDEN} to every reader of a shared page. */
    public static final String REVIEW_HIDDEN = "(q.audience IS NOT DISTINCT FROM 'BOARD')";

    /**
     * Native SQL on review alias {@code q}: the time by which a list sorts and filters the review. A {@code HIDDEN}
     * review has its UTC day, the value that {@link ReviewContentStates#day} gives its {@code createdAt}. So sorting and
     * filtering do not reveal a time that the row hides (ADR 0125 decision 14).
     */
    public static final String REVIEW_LISTED_AT = "(CASE WHEN " + REVIEW_HIDDEN
            + " THEN date_trunc('day', q.created_at AT TIME ZONE 'UTC') AT TIME ZONE 'UTC' ELSE q.created_at END)";

    /**
     * Native SQL on review alias {@code q}: {@link #REVIEW_LISTED_AT} is in {@code [:from, :to)}. The plain bounds on
     * {@code created_at} follow from it, because a day starts at or before its time, so they drop no hidden review.
     */
    public static final String REVIEW_LISTED_IN_WINDOW = "q.created_at>=:from"
            + " AND q.created_at<CAST(:to AS timestamptz)+interval '1 day'"
            + " AND " + REVIEW_LISTED_AT + ">=:from AND " + REVIEW_LISTED_AT + "<:to";

    /** Native SQL on result alias {@code r}: it is not the result of a board review. */
    public static final String RESULT = "NOT EXISTS (SELECT 1 FROM review board_review"
            + " WHERE board_review.id = r.review_id AND board_review.workspace_id = r.workspace_id"
            + " AND board_review.audience = 'BOARD')";

    /**
     * Findings in ordinary Practice reviews (ADR 0125, amendment of 6 December, item 5). A staff role grants no
     * access to personal findings.
     */
    public static final String STAFF_RESULT = "EXISTS (SELECT 1 FROM review staff_review"
            + " WHERE staff_review.id = r.review_id AND staff_review.workspace_id = r.workspace_id"
            + " AND staff_review.audience = 'OPERATIONAL')";

    /**
     * Native SQL for a shared feedback read, on alias {@code f}. A copy in a person's conversation is private, including
     * its existence and delivery time (ADR 0125). Apply this before any shared projection, including counts on an
     * already authorized review or result.
     */
    public static final String FEEDBACK_READABLE = "f.destination IN ('ON_WORK','PRACTICE_PAGE')";

    private static final String JPQL_BOARD = "de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience.BOARD";

    /** JPQL on {@code ReviewJob j}: it is not a run of a board review. */
    public static final String JPQL_JOB = "NOT EXISTS (SELECT 1 FROM Review board_review"
            + " WHERE board_review.id = j.reviewId AND board_review.workspaceId = j.workspaceId"
            + " AND board_review.audience = " + JPQL_BOARD + ")";

    /** JPQL on {@code Result r}, as {@link #RESULT}. */
    public static final String JPQL_RESULT = "NOT EXISTS (SELECT 1 FROM Review board_review"
            + " WHERE board_review.id = r.reviewId AND board_review.workspaceId = r.workspaceId"
            + " AND board_review.audience = " + JPQL_BOARD + ")";

    private BoardAudience() {}

    /** For a reader that holds the review: whether today's routes show its content. */
    public static boolean shown(Review review) {
        return !BoardReviews.is(review);
    }
}
