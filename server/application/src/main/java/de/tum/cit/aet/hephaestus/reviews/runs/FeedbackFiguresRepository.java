package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository.SHARED;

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
            value = "SELECT r.review_id, CAST(count(DISTINCT f.id) AS int) " + SHARED
                    + " AND r.review_id IN (:ids) GROUP BY r.review_id",
            nativeQuery = true)
    List<ReviewFeedbackCounts.Tally> byReview(long ws, Collection<UUID> ids);

    @Query(
            value = "SELECT f.check_id, CAST(count(DISTINCT f.id) AS int) " + SHARED
                    + " AND f.check_id IN (:ids) GROUP BY f.check_id",
            nativeQuery = true)
    List<ReviewFeedbackCounts.Tally> byCheck(long ws, Collection<UUID> ids);

    @Query(
            value = "SELECT r.review_id, min(p.delivered_at) " + SHARED
                    + " AND r.review_id IN (:ids) GROUP BY r.review_id",
            nativeQuery = true)
    List<ReviewFeedbackCounts.FirstTimes> firstTimes(long ws, Collection<UUID> ids);

    String IN_WINDOW = SHARED + " AND p.delivered_at >= :from AND p.delivered_at < :to";

    @Query(value = """
        WITH pieces AS (
            SELECT f.id, r.review_id, r.practice_id, 'DELIVERED' AS state
        """ + IN_WINDOW + " " + """
        )
        SELECT practice_id, state, CAST(count(DISTINCT id) AS int) AS pieces, CAST(count(DISTINCT review_id) AS int) AS reviews
        FROM pieces
        GROUP BY GROUPING SETS ((practice_id,state),(state),())
        HAVING GROUPING(practice_id)=1 OR practice_id IS NOT NULL
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.StateCount> states(long ws, Instant from, Instant to);

    @Query(value = """
        SELECT practice_id, CAST(count(DISTINCT review_id) AS int)
        FROM (
          SELECT r.practice_id, r.review_id FROM review_check r
          WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_CHECK + " " + """
          UNION ALL
          SELECT r.practice_id, r.review_id
        """ + IN_WINDOW + " " + """
        ) parts GROUP BY practice_id
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.PracticeCount> practices(long ws, Instant from, Instant to);

    @Query(value = """
        SELECT width_bucket(CAST(extract(epoch FROM p.delivered_at) AS float8), CAST(:starts AS float8[])) AS bucket,
            r.review_id, CAST(count(DISTINCT f.id) AS int)
        """ + IN_WINDOW + " " + """
        GROUP BY bucket, r.review_id
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.BucketReview> buckets(long ws, Instant from, Instant to, Long[] starts);
}
