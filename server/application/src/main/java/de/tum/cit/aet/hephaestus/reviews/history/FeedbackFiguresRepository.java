package de.tum.cit.aet.hephaestus.reviews.history;

import static de.tum.cit.aet.hephaestus.reviews.checks.SharedFeedback.SHARED;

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
    /** The versions that these reviews said, also as the last review before a person changed the Finding. */
    @Query(
            value =
                    "SELECT r.id AS owner, v.id AS version, v.recorded_at AS storedAt FROM public.finding_version_view v"
                            + SHARED + """
        WHERE v.workspace_id=:ws AND r.id IN (:ids) AND v.finding_id IN (
          SELECT b.finding_id FROM reviews.finding_version b WHERE b.workspace_id=:ws AND b.review_id IN (:ids))
        """,
            nativeQuery = true)
    List<ReviewFeedbackCounts.Said> ofReviews(long ws, Collection<UUID> ids);

    @Query(value = """
        SELECT l.check_id AS owner, v.id AS version, v.recorded_at AS storedAt FROM reviews.check_finding l
        JOIN public.finding_version_view v ON v.workspace_id=l.workspace_id AND v.id=l.finding_version_id
        """ + SHARED + " WHERE l.workspace_id=:ws AND l.check_id IN (:ids)", nativeQuery = true)
    List<ReviewFeedbackCounts.Said> ofChecks(long ws, Collection<UUID> ids);

    String TOLD = "FROM public.finding_version_view v" + SHARED
            + " WHERE v.workspace_id=:ws AND v.id=ANY(CAST(:versions AS uuid[]))";

    @Query(value = "SELECT r.id AS owner, v.id AS version, v.recorded_at AS storedAt " + TOLD, nativeQuery = true)
    List<ReviewFeedbackCounts.Said> reviewsOf(long ws, UUID[] versions);

    String PRACTICES = """
        JOIN public.finding_entry_view links ON links.finding_version_id=told.id AND links.workspace_id=told.workspace_id
        JOIN public.learning_entry_view e ON e.id=links.learning_entry_id AND e.workspace_id=told.workspace_id
          AND e.type='PRACTICE'
        """;

    @Query(value = """
        WITH told AS (SELECT v.id, v.workspace_id, r.id AS review_id
        """ + TOLD + """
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
    List<ReviewFeedbackCounts.StateCount> states(long ws, UUID[] versions);

    /** A review can have several answers and deliveries for the same practice in this window. */
    @Query(
            value = """
        WITH told AS (SELECT v.id, v.workspace_id, r.id AS review_id
        """ + TOLD + """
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
    List<ReviewFeedbackCounts.PracticeCount> practices(long ws, UUID[] versions, Instant from, Instant to);
}
