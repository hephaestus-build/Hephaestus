package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.checks.SharedFeedback.TOLD;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface FeedbackFiguresRepository extends Repository<ReviewCheck, UUID> {
    @Query(
            value = "SELECT r.id, CAST(count(DISTINCT v.id) AS int) " + TOLD + " AND r.id IN (:ids) GROUP BY r.id",
            nativeQuery = true)
    List<ReviewFeedbackCounts.Tally> byReview(long ws, Collection<UUID> ids);

    @Query(value = """
        SELECT l.check_id, CAST(count(DISTINCT told.id) AS int) FROM reviews.check_finding l
        JOIN (SELECT v.id, v.workspace_id
        """ + TOLD + """
          AND v.id IN (SELECT a.finding_version_id FROM reviews.check_finding a
            WHERE a.workspace_id=:ws AND a.check_id IN (:ids))
        ) told ON told.id=l.finding_version_id AND told.workspace_id=l.workspace_id
        WHERE l.workspace_id=:ws AND l.check_id IN (:ids) GROUP BY l.check_id
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.Tally> byCheck(long ws, Collection<UUID> ids);

    @Query(value = "SELECT r.id, min(p.delivered_at) " + TOLD + " AND r.id IN (:ids) GROUP BY r.id", nativeQuery = true)
    List<ReviewFeedbackCounts.FirstTimes> firstTimes(long ws, Collection<UUID> ids);

    String IN_WINDOW = TOLD + " AND p.delivered_at >= :from AND p.delivered_at < :to";

    /** The practices that each told Finding is based on, by their key. */
    String PRACTICES = """
        JOIN reviews.finding_basis b ON b.finding_version_id=told.id AND b.workspace_id=told.workspace_id
        JOIN public.learning_entry_view e ON e.id=b.learning_entry_id AND e.workspace_id=b.workspace_id
        """;

    @Query(value = """
        WITH told AS (SELECT v.id, v.workspace_id, r.id AS review_id
        """ + IN_WINDOW + """
        ), pieces AS (
            SELECT told.id, told.review_id, CAST(NULL AS text) AS practice, 'DELIVERED' AS state FROM told
            UNION ALL
            SELECT told.id, told.review_id, e.key, 'DELIVERED' FROM told
        """ + PRACTICES + """
        )
        SELECT practice, state, CAST(count(DISTINCT id) AS int) AS pieces, CAST(count(DISTINCT review_id) AS int) AS reviews
        FROM pieces
        GROUP BY GROUPING SETS ((practice,state),())
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.StateCount> states(long ws, Instant from, Instant to);

    /** The checks name their practice by its ID, and the feedback names it by its key. */
    @Query(value = """
        WITH told AS (SELECT v.id, v.workspace_id, r.id AS review_id
        """ + IN_WINDOW + """
        )
        SELECT r.practice_id, CAST(NULL AS text) AS practice, r.review_id FROM review_check r
        WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_CHECK + " " + """
        UNION
        SELECT CAST(NULL AS bigint), e.key, told.review_id FROM told
        """ + PRACTICES, nativeQuery = true)
    List<ReviewFeedbackCounts.PracticeReview> practices(long ws, Instant from, Instant to);

    @Query(value = """
        SELECT width_bucket(CAST(extract(epoch FROM p.delivered_at) AS float8), CAST(:starts AS float8[])) AS bucket,
            r.id, CAST(count(DISTINCT v.id) AS int)
        """ + IN_WINDOW + " " + """
        GROUP BY bucket, r.id
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.BucketReview> buckets(long ws, Instant from, Instant to, Long[] starts);
}
