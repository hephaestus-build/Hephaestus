package de.tum.cit.aet.hephaestus.reviews.history;

import static de.tum.cit.aet.hephaestus.reviews.checks.SharedFeedback.TOLD;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface FeedbackFiguresRepository extends Repository<Review, UUID> {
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

    @Query(
            value = "SELECT DISTINCT ON (r.id) r.id, v.recorded_at, p.delivered_at " + TOLD
                    + " AND r.id IN (:ids) ORDER BY r.id, p.delivered_at, v.recorded_at",
            nativeQuery = true)
    List<ReviewFeedbackCounts.FirstTimes> firstTimes(long ws, Collection<UUID> ids);

    String IN_WINDOW = TOLD + " AND p.delivered_at >= :from AND p.delivered_at < :to";

    /** One piece can name a practice both as its basis and as a related entry. */
    String PRACTICES = """
        JOIN LATERAL (
          SELECT b.learning_entry_id FROM reviews.finding_basis b
            WHERE b.finding_version_id=told.id AND b.workspace_id=told.workspace_id
          UNION
          SELECT l.learning_entry_id FROM reviews.finding_learning l
            WHERE l.finding_version_id=told.id AND l.workspace_id=told.workspace_id
        ) links ON true
        JOIN public.learning_entry_view e ON e.id=links.learning_entry_id AND e.workspace_id=told.workspace_id
          AND e.type='PRACTICE'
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

    /** A review can have several answers and deliveries for the same practice in this window. */
    @Query(
            value = """
        WITH told AS (SELECT v.id, v.workspace_id, r.id AS review_id
        """ + IN_WINDOW + """
        ), answers AS (
            SELECT c.workspace_id,c.criterion_version_id,c.review_id
        """ + ReviewOverviewRepository.ANSWERS + """
        ), contributions AS (
            SELECT practice.key, a.review_id FROM answers a
        """
                    + ReviewOverviewRepository.BY_PRACTICE + """
            WHERE practice.key IS NOT NULL
            UNION ALL
            SELECT e.key, told.review_id FROM told
        """ + PRACTICES + """
        )
        SELECT key, CAST(count(DISTINCT review_id) AS int) FROM contributions GROUP BY key
        """,
            nativeQuery = true)
    List<ReviewFeedbackCounts.PracticeCount> practices(long ws, Instant from, Instant to);

    @Query(value = """
        SELECT width_bucket(CAST(extract(epoch FROM p.delivered_at) AS float8), CAST(:starts AS float8[])) AS bucket,
            r.id, CAST(count(DISTINCT v.id) AS int)
        """ + IN_WINDOW + " " + """
        GROUP BY bucket, r.id
        """, nativeQuery = true)
    List<ReviewFeedbackCounts.BucketReview> buckets(long ws, Instant from, Instant to, Long[] starts);
}
