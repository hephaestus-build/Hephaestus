package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import org.springframework.modulith.NamedInterface;

/**
 * The spelling of "not the content of a {@code TEAM} review and not of a private review ({@link PrivateReviews})" for
 * the routes, jobs and exports that read the tables of Reviews (ADR 0167 decision 3). Feedback reads of the Mentor that
 * use the audience stored with the feedback have {@code FeedbackAudience} instead. Current team members read a
 * team review's content. Shared readers bind {@link #RESULT_READABLE} and {@link #FEEDBACK_READABLE} through
 * {@link TeamContentReader}. These fragments also drop reviews in {@code :endedReviews}. The version's state belongs
 * to another module, so the read asks for it once and binds the
 * answer. Readers of other audiences use the fragments below to exclude team content.
 *
 * <p>Shared feedback reads also exclude private conversations before selecting or counting pieces. The fragments are
 * constants, so a {@code @Query} can concatenate them. A correlated subquery has to name the row it guards, so
 * {@link #RESULT} reads result alias {@code r} and {@link #FEEDBACK} reads feedback alias {@code f}; a statement with
 * another alias renames it. The correlated {@code NOT EXISTS} reads one review by its key;
 * {@code review_id NOT IN (SELECT ...)} would scan every review, which has no index on its audience.
 *
 * <p>Where two reviews meet (reuse, the previous result, history, the baseline), the rule is the team boundary instead,
 * written inline: {@code a.audience_team_id IS NOT DISTINCT FROM b.audience_team_id}.
 */
@NamedInterface(name = "review", propagate = false)
public final class TeamAudience {

    private static final String PRIVATE = "(team_audience_review.audience = 'PERSONAL'"
            + " AND team_audience_review.version_kind = 'SUBMITTED_VERSION')";

    /** Native SQL on review alias {@code q}: neither a team's review nor a private review. */
    public static final String REVIEW_Q = "(q.audience IS DISTINCT FROM 'TEAM'"
            + " AND NOT (q.audience = 'PERSONAL' AND q.version_kind = 'SUBMITTED_VERSION'))";

    /** As {@link #REVIEW_Q}, on review alias {@code r}. */
    public static final String REVIEW_R = "(r.audience IS DISTINCT FROM 'TEAM'"
            + " AND NOT (r.audience = 'PERSONAL' AND r.version_kind = 'SUBMITTED_VERSION'))";

    /** As {@link #REVIEW_Q}, on review alias {@code v}. */
    public static final String REVIEW_V =
            "(v.audience IS DISTINCT FROM 'TEAM' AND NOT " + PrivateReviews.REVIEW_V + ")";

    /** As {@link #REVIEW_Q}, on review alias {@code rv}. */
    public static final String REVIEW_RV = "(rv.audience IS DISTINCT FROM 'TEAM'"
            + " AND NOT (rv.audience = 'PERSONAL' AND rv.version_kind = 'SUBMITTED_VERSION'))";

    /**
     * Native SQL on review alias {@code q}: the review is {@code HIDDEN} to a reader of {@code :readableTeams}, as
     * {@link TeamReaders#readable} decides it in code. A private review is hidden from every reader of a shared page.
     */
    public static final String REVIEW_HIDDEN = "(COALESCE(q.audience = 'PERSONAL'"
            + " AND q.version_kind = 'SUBMITTED_VERSION', false) OR (q.audience = 'TEAM'"
            + " AND NOT COALESCE(q.audience_team_id = ANY(CAST(:readableTeams AS uuid[])), false)))";

    /** Native SQL: the review's content belongs to one team, or to the one member who asked for a private review. */
    private static final String CLOSED = "(team_audience_review.audience = 'TEAM' OR " + PRIVATE + ")";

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
    static final String REVIEW_LISTED_FROM = "q.created_at>=:from AND " + REVIEW_LISTED_AT + ">=:from";

    static final String REVIEW_LISTED_BEFORE =
            "q.created_at<CAST(:to AS timestamptz)+interval '1 day' AND " + REVIEW_LISTED_AT + "<:to";
    static final String REVIEW_LISTED_IN_WINDOW = REVIEW_LISTED_FROM + " AND " + REVIEW_LISTED_BEFORE;

    /** Native SQL on result alias {@code r}: it is not the result of a team's review or of a private review. */
    public static final String RESULT = "NOT EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = r.review_id AND team_audience_review.workspace_id = r.workspace_id"
            + " AND " + CLOSED + ")";

    /**
     * Native SQL on feedback alias {@code f}: it is not from a team review, and it rests on no result of one. A
     * statement with it reads {@code review} and {@code result}, so a class that a conversation calls directly asks
     * {@code FeedbackVisibilityService.shown} instead ({@code AssessmentBoundaryArchitectureTest}).
     */
    public static final String FEEDBACK = "(NOT EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = f.review_id AND team_audience_review.workspace_id = f.workspace_id"
            + " AND " + CLOSED + ")"
            + " AND NOT EXISTS (SELECT 1 FROM text_source team_audience_basis"
            + " JOIN result team_audience_result ON team_audience_result.id = team_audience_basis.result_id"
            + " AND team_audience_result.workspace_id = team_audience_basis.workspace_id"
            + " JOIN review team_audience_source ON team_audience_source.id = team_audience_result.review_id"
            + " AND team_audience_source.workspace_id = team_audience_result.workspace_id"
            + " WHERE team_audience_basis.feedback_id = f.id AND team_audience_basis.workspace_id = f.workspace_id"
            + " AND (team_audience_source.audience = 'TEAM' OR (team_audience_source.audience = 'PERSONAL'"
            + " AND team_audience_source.version_kind = 'SUBMITTED_VERSION'))))";

    private static final String ENDED = "team_audience_review.id = ANY(CAST(:endedReviews AS uuid[]))";
    private static final String NOT_READABLE = " AND (" + PRIVATE + " OR (team_audience_review.audience = 'TEAM'"
            + " AND (NOT (team_audience_review.audience_team_id = ANY(CAST(:readableTeams AS uuid[]))) OR " + ENDED
            + ")))";

    /** Native SQL for a shared result read, on alias {@code r}. */
    public static final String RESULT_READABLE = "NOT EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = r.review_id AND team_audience_review.workspace_id = r.workspace_id"
            + NOT_READABLE + ")";

    /**
     * Findings in ordinary Practice reviews (ADR 0125, amendment of 6 December, item 5). A staff role grants no
     * access to personal findings. A current team member reads a team's findings until the version ends.
     */
    public static final String STAFF_RESULT = "EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = r.review_id AND team_audience_review.workspace_id = r.workspace_id"
            + " AND (team_audience_review.audience = 'OPERATIONAL' OR (team_audience_review.audience = 'TEAM'"
            + " AND team_audience_review.audience_team_id = ANY(CAST(:readableTeams AS uuid[]))"
            + " AND NOT (" + ENDED + "))))";

    private static final String OF_TEAM = " AND team_audience_review.audience = 'TEAM'";
    private static final String FEEDBACK_REVIEW = "NOT EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = f.review_id AND team_audience_review.workspace_id = f.workspace_id";
    private static final String FEEDBACK_BASIS_REVIEW = "NOT EXISTS (SELECT 1 FROM text_source team_audience_basis"
            + " JOIN result team_audience_result ON team_audience_result.id = team_audience_basis.result_id"
            + " AND team_audience_result.workspace_id = team_audience_basis.workspace_id"
            + " JOIN review team_audience_review ON team_audience_review.id = team_audience_result.review_id"
            + " AND team_audience_review.workspace_id = team_audience_result.workspace_id"
            + " WHERE team_audience_basis.feedback_id = f.id AND team_audience_basis.workspace_id = f.workspace_id";

    // A copy in a person's conversation is private, including its existence and delivery time (ADR 0125).
    // Apply this before any shared projection, including counts on an already authorized review or result.
    private static final String SHARED_DESTINATIONS = "f.destination IN ('ON_WORK','PRACTICE_PAGE') AND ";

    /** Native SQL for a shared feedback read, on alias {@code f}. */
    public static final String FEEDBACK_READABLE = SHARED_DESTINATIONS + "(" + FEEDBACK_REVIEW + NOT_READABLE + ") AND "
            + FEEDBACK_BASIS_REVIEW + NOT_READABLE + "))";

    /**
     * Native SQL on alias {@code f}, for availability on a read that already decides the audience. Only reviews may use
     * it, because it reads their tables. Another module asks {@link TeamContent#endedReview} and
     * {@link TeamContent#endedResult}.
     */
    public static final String FEEDBACK_AVAILABLE = SHARED_DESTINATIONS + "(CAST(:endedReviews AS uuid[]) = '{}' OR ("
            + FEEDBACK_REVIEW + OF_TEAM + " AND " + ENDED + ") AND " + FEEDBACK_BASIS_REVIEW + OF_TEAM + " AND " + ENDED
            + ")))";

    private static final String TEAM = "de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience.TEAM";
    private static final String PERSONAL = "de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience.PERSONAL";
    private static final String SUBMITTED = "de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind.SUBMITTED_VERSION";
    private static final String JPQL_CLOSED = "(team_audience_review.audience = " + TEAM
            + " OR (team_audience_review.audience = " + PERSONAL + " AND team_audience_review.versionKind = "
            + SUBMITTED + "))";

    /** JPQL on {@code ReviewJob j}: it is not a run of a team review. */
    public static final String JPQL_JOB = "NOT EXISTS (SELECT 1 FROM Review team_audience_review"
            + " WHERE team_audience_review.id = j.reviewId AND team_audience_review.workspaceId = j.workspaceId"
            + " AND " + JPQL_CLOSED + ")";

    /** JPQL on {@code Result r}, as {@link #RESULT}. */
    public static final String JPQL_RESULT = "NOT EXISTS (SELECT 1 FROM Review team_audience_review"
            + " WHERE team_audience_review.id = r.reviewId AND team_audience_review.workspaceId = r.workspaceId"
            + " AND " + JPQL_CLOSED + ")";

    /** JPQL on {@code Feedback f}, as {@link #FEEDBACK}. */
    public static final String JPQL_FEEDBACK = "(NOT EXISTS (SELECT 1 FROM Review team_audience_review"
            + " WHERE team_audience_review.id = f.reviewId AND team_audience_review.workspaceId = f.workspaceId"
            + " AND " + JPQL_CLOSED + ")"
            + " AND NOT EXISTS (SELECT 1 FROM TextSource team_audience_basis, Result team_audience_result,"
            + " Review team_audience_source WHERE team_audience_basis.feedbackId = f.id"
            + " AND team_audience_basis.workspaceId = f.workspaceId"
            + " AND team_audience_result.id = team_audience_basis.resultId"
            + " AND team_audience_result.workspaceId = team_audience_basis.workspaceId"
            + " AND team_audience_source.id = team_audience_result.reviewId"
            + " AND team_audience_source.workspaceId = team_audience_result.workspaceId"
            + " AND (team_audience_source.audience = " + TEAM + " OR (team_audience_source.audience = " + PERSONAL
            + " AND team_audience_source.versionKind = " + SUBMITTED + "))))";

    private TeamAudience() {}

    /** For a reader that holds the review: whether today's routes show its content. */
    public static boolean shown(Review review) {
        return review.getAudience() != ReviewAudience.TEAM && !PrivateReviews.is(review);
    }
}
