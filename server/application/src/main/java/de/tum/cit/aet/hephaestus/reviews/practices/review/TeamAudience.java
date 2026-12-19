package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.mentor.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackBasis;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import java.util.Objects;
import org.springframework.data.jpa.domain.Specification;

/**
 * The one spelling of "not the content of a {@code TEAM} review", for every route, job and export that exists today
 * (ADR 0167 decision 3). Current team members read its content. Shared readers bind {@link #RESULT_READABLE} and
 * {@link #FEEDBACK_READABLE} through {@link TeamContentReader}. These fragments also drop reviews in
 * {@code :endedReviews}. The version's state belongs to another module, so the read asks for it once and binds the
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
public final class TeamAudience {

    /** Native SQL, after a review alias: {@code "q." + REVIEW}. */
    public static final String REVIEW = "audience IS DISTINCT FROM 'TEAM'";

    /**
     * Native SQL on review alias {@code q}: the review is {@code HIDDEN} to a reader of {@code :readableTeams}, as
     * {@link TeamReaders#readable} decides it in code.
     */
    public static final String REVIEW_HIDDEN = "(q.audience = 'TEAM'"
            + " AND NOT COALESCE(q.audience_team_id = ANY(CAST(:readableTeams AS uuid[])), false))";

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

    /** Native SQL on result alias {@code r}: it is not the result of a team review. */
    public static final String RESULT = "NOT EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = r.review_id AND team_audience_review.workspace_id = r.workspace_id"
            + " AND team_audience_review.audience = 'TEAM')";

    /**
     * Native SQL on feedback alias {@code f}: it is not from a team review, and it rests on no result of one. A
     * statement with it reads {@code review} and {@code result}, so a class that a conversation calls directly asks
     * {@code FeedbackVisibilityService.shown} instead ({@code AssessmentBoundaryArchitectureTest}).
     */
    public static final String FEEDBACK = "(NOT EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = f.review_id AND team_audience_review.workspace_id = f.workspace_id"
            + " AND team_audience_review.audience = 'TEAM')"
            + " AND NOT EXISTS (SELECT 1 FROM feedback_basis team_audience_basis"
            + " JOIN result team_audience_result ON team_audience_result.id = team_audience_basis.result_id"
            + " AND team_audience_result.workspace_id = team_audience_basis.workspace_id"
            + " JOIN review team_audience_source ON team_audience_source.id = team_audience_result.review_id"
            + " AND team_audience_source.workspace_id = team_audience_result.workspace_id"
            + " WHERE team_audience_basis.feedback_id = f.id AND team_audience_basis.workspace_id = f.workspace_id"
            + " AND team_audience_source.audience = 'TEAM'))";

    private static final String ENDED = "team_audience_review.id = ANY(CAST(:endedReviews AS uuid[]))";
    private static final String NOT_READABLE =
            " AND (NOT (team_audience_review.audience_team_id = ANY(CAST(:readableTeams AS uuid[])))" + " OR " + ENDED
                    + ")";

    /** Native SQL for a shared result read, on alias {@code r}. */
    public static final String RESULT_READABLE = "NOT EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = r.review_id AND team_audience_review.workspace_id = r.workspace_id"
            + " AND team_audience_review.audience = 'TEAM'" + NOT_READABLE + ")";

    /**
     * Findings in ordinary Practice reviews (ADR 0125, amendment of 6 December, item 5). A staff role grants no
     * access to personal findings. A current team member reads a team's findings until the version ends.
     */
    public static final String STAFF_RESULT = "EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = r.review_id AND team_audience_review.workspace_id = r.workspace_id"
            + " AND (team_audience_review.audience = 'OPERATIONAL' OR (team_audience_review.audience = 'TEAM'"
            + " AND team_audience_review.audience_team_id = ANY(CAST(:readableTeams AS uuid[]))"
            + " AND NOT (" + ENDED + "))))";

    private static final String FEEDBACK_REVIEW = "NOT EXISTS (SELECT 1 FROM review team_audience_review"
            + " WHERE team_audience_review.id = f.review_id AND team_audience_review.workspace_id = f.workspace_id"
            + " AND team_audience_review.audience = 'TEAM'";
    private static final String FEEDBACK_BASIS_REVIEW = "NOT EXISTS (SELECT 1 FROM feedback_basis team_audience_basis"
            + " JOIN result team_audience_result ON team_audience_result.id = team_audience_basis.result_id"
            + " AND team_audience_result.workspace_id = team_audience_basis.workspace_id"
            + " JOIN review team_audience_review ON team_audience_review.id = team_audience_result.review_id"
            + " AND team_audience_review.workspace_id = team_audience_result.workspace_id"
            + " WHERE team_audience_basis.feedback_id = f.id AND team_audience_basis.workspace_id = f.workspace_id"
            + " AND team_audience_review.audience = 'TEAM'";

    // A copy in a person's conversation is private, including its existence and delivery time (ADR 0125).
    // Apply this before any shared projection, including counts on an already authorized review or result.
    private static final String SHARED_DESTINATIONS = "f.destination IN ('ON_WORK','PRACTICE_PAGE') AND ";

    /** Native SQL for a shared feedback read, on alias {@code f}. */
    public static final String FEEDBACK_READABLE = SHARED_DESTINATIONS + "(" + FEEDBACK_REVIEW + NOT_READABLE + ") AND "
            + FEEDBACK_BASIS_REVIEW + NOT_READABLE + "))";

    /** Native SQL on alias {@code f}, for availability on a read that already decides the audience. */
    public static final String FEEDBACK_AVAILABLE = SHARED_DESTINATIONS + "(CAST(:endedReviews AS uuid[]) = '{}' OR ("
            + FEEDBACK_REVIEW + " AND " + ENDED + ") AND " + FEEDBACK_BASIS_REVIEW + " AND " + ENDED + ")))";

    private static final String TEAM = "de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience.TEAM";

    /** JPQL on {@code Result r}, as {@link #RESULT}. */
    public static final String JPQL_RESULT = "NOT EXISTS (SELECT 1 FROM Review team_audience_review"
            + " WHERE team_audience_review.id = r.reviewId AND team_audience_review.workspaceId = r.workspaceId"
            + " AND team_audience_review.audience = " + TEAM + ")";

    /** JPQL on {@code Feedback f}, as {@link #FEEDBACK}. */
    public static final String JPQL_FEEDBACK = "(NOT EXISTS (SELECT 1 FROM Review team_audience_review"
            + " WHERE team_audience_review.id = f.reviewId AND team_audience_review.workspaceId = f.workspaceId"
            + " AND team_audience_review.audience = " + TEAM + ")"
            + " AND NOT EXISTS (SELECT 1 FROM FeedbackBasis team_audience_basis, Result team_audience_result,"
            + " Review team_audience_source WHERE team_audience_basis.feedbackId = f.id"
            + " AND team_audience_basis.workspaceId = f.workspaceId"
            + " AND team_audience_result.id = team_audience_basis.resultId"
            + " AND team_audience_result.workspaceId = team_audience_basis.workspaceId"
            + " AND team_audience_source.id = team_audience_result.reviewId"
            + " AND team_audience_source.workspaceId = team_audience_result.workspaceId"
            + " AND team_audience_source.audience = " + TEAM + "))";

    private TeamAudience() {}

    /** For a reader that holds the review: whether today's routes show its content. */
    public static boolean shown(Review review) {
        return review.getAudience() != ReviewAudience.TEAM;
    }

    /** Criteria, for a reader built as a {@link Specification}, as {@link #FEEDBACK}. */
    public static Specification<Feedback> feedbackShown() {
        return (feedback, criteria, cb) -> {
            var query = Objects.requireNonNull(criteria);
            var own = query.subquery(Integer.class);
            var review = own.from(Review.class);
            own.select(cb.literal(1))
                    .where(
                            cb.equal(review.get("id"), feedback.get("reviewId")),
                            cb.equal(review.get("workspaceId"), feedback.get("workspaceId")),
                            cb.equal(review.get("audience"), ReviewAudience.TEAM));
            var basis = query.subquery(Integer.class);
            var edge = basis.from(FeedbackBasis.class);
            var result = basis.from(Result.class);
            var source = basis.from(Review.class);
            basis.select(cb.literal(1))
                    .where(
                            cb.equal(edge.get("feedbackId"), feedback.get("id")),
                            cb.equal(edge.get("workspaceId"), feedback.get("workspaceId")),
                            cb.equal(result.get("id"), edge.get("resultId")),
                            cb.equal(result.get("workspaceId"), edge.get("workspaceId")),
                            cb.equal(source.get("id"), result.get("reviewId")),
                            cb.equal(source.get("workspaceId"), result.get("workspaceId")),
                            cb.equal(source.get("audience"), ReviewAudience.TEAM));
            return cb.and(cb.not(cb.exists(own)), cb.not(cb.exists(basis)));
        };
    }
}
