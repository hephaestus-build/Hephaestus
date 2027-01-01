package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackCounts;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface FeedbackFiguresRepository extends Repository<Feedback, UUID> {
    /** Each piece counts once per practice. The overall count also includes pieces without a staff check. */
    @Query(value = """
        WITH pieces AS (
          SELECT f.id,f.review_id,f.state,r.practice_id
          FROM feedback f
          LEFT JOIN text_source b ON b.workspace_id=f.workspace_id AND b.feedback_id=f.id
          LEFT JOIN review_check r ON r.workspace_id=b.workspace_id AND r.id=b.check_id AND\s""" + BoardAudience.STAFF_CHECK + """
          WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s""" + BoardAudience.FEEDBACK_READABLE + """
        )
        SELECT practice_id, state, CAST(count(DISTINCT id) AS int) AS pieces, CAST(count(DISTINCT review_id) AS int) AS reviews
        FROM pieces
        GROUP BY GROUPING SETS ((practice_id,state),(state),())
        HAVING GROUPING(practice_id)=1 OR practice_id IS NOT NULL
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.StateCount> states(long ws, Instant from, Instant to);

    /** A review can contribute both a check and feedback. The linked check can predate the window. */
    @Query(
            value = """
        SELECT practice_id, CAST(count(DISTINCT review_id) AS int) AS reviews
        FROM (
          SELECT r.practice_id, r.review_id FROM review_check r
          WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_CHECK + """
          UNION ALL
          SELECT r.practice_id, f.review_id FROM feedback f
          JOIN text_source b ON b.workspace_id=f.workspace_id AND b.feedback_id=f.id
          JOIN review_check r ON r.workspace_id=b.workspace_id AND r.id=b.check_id
          WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s""" + BoardAudience.FEEDBACK_READABLE + " AND "
                    + BoardAudience.STAFF_CHECK + """
        ) parts GROUP BY practice_id
        """,
            nativeQuery = true)
    List<ReviewFeedbackCounts.PracticeCount> practices(long ws, Instant from, Instant to);

    @Query(value = """
        SELECT width_bucket(CAST(extract(epoch FROM f.created_at) AS float8), CAST(:starts AS float8[])) AS bucket,
            f.review_id, CAST(count(*) AS int) AS pieces
        FROM feedback f
        WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s""" + BoardAudience.FEEDBACK_READABLE + """
        GROUP BY bucket, f.review_id
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.BucketReview> buckets(long ws, Instant from, Instant to, Long[] starts);

    @Query(value = """
        SELECT f.review_id,
          MIN(cp.posted_at) AS postedAt,
          MIN(f.delivered_at) FILTER (WHERE f.destination='PRACTICE_PAGE') AS readAt
        FROM feedback f
        LEFT JOIN feedback_copy c ON c.feedback_id=f.id AND c.workspace_id=f.workspace_id
          AND f.destination='ON_WORK' AND f.checks->'APPROVED' IS NULL
        LEFT JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
        WHERE f.workspace_id=:workspaceId AND f.review_id IN (:ids) AND\s""" + BoardAudience.FEEDBACK_READABLE + """
        GROUP BY f.review_id
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.FirstTimes> firstTimes(long workspaceId, Collection<UUID> ids);

    @Query(value = """
        SELECT COUNT(*) AS pieces, COUNT(DISTINCT f.review_id) AS reviews FROM feedback f
        WHERE f.workspace_id=:workspaceId AND f.stop_reason='ITEM_MERGED'
          AND f.created_at>=:from AND f.created_at<:to AND\s""" + BoardAudience.FEEDBACK_READABLE, nativeQuery = true)
    ReviewFeedbackCounts.Withheld withheldAfterMerge(long workspaceId, Instant from, Instant to);
}
