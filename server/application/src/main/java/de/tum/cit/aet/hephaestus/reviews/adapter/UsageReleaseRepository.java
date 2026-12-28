package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The counts of reviews and results for the public usage page. The trial and the board filter of each of these figures live
 * on the review, so one query counts them.
 */
interface UsageReleaseRepository extends Repository<Review, UUID> {

    /**
     * The raw counts of each half-year from {@code from} through the half-year that starts at {@code through}, from
     * event time in UTC. Trials count nowhere. Each figure comes with the number of workspaces that add to it and the
     * largest part of one workspace, so that the dominance rule can apply; no workspace leaves the query.
     */
    @WorkspaceAgnostic("Instance totals over every workspace for the public usage page; only sanitized figures leave"
            + " the release (ADR 0153)")
    @NativeQuery("""
            WITH periods AS (
                SELECT to_char(s, 'YYYY-MM') AS period,
                       s AT TIME ZONE 'UTC' AS starts,
                       (s + INTERVAL '6 months') AT TIME ZONE 'UTC' AS ends
                FROM generate_series(CAST(:from AS timestamp), CAST(:through AS timestamp), INTERVAL '6 months') AS s
            ),
            reviews AS (
                SELECT p.period, r.id, r.workspace_id
                FROM review r
                JOIN periods p ON r.created_at >= p.starts AND r.created_at < p.ends
                WHERE r.""" + ReviewRepository.REVIEWED_WORK + " AND " + BoardAudience.REVIEW_R + "\n" + """
            ),
            counts AS (
                SELECT r.period, 'PRACTICE_REVIEWS' AS figure, r.workspace_id, count(*) AS n
                FROM reviews r
                JOIN review_practice rp ON rp.review_id = r.id AND rp.workspace_id = r.workspace_id
                GROUP BY r.period, r.workspace_id
                UNION ALL
                SELECT r.period, 'REVIEWED_WORK', r.workspace_id, count(DISTINCT ri.item_id)
                FROM reviews r
                JOIN review_item ri ON ri.review_id = r.id AND ri.workspace_id = r.workspace_id
                JOIN practice pr ON pr.id = ri.practice_id AND pr.workspace_id = ri.workspace_id
                WHERE ri.state IN ('JUDGED', 'REUSED') AND pr.kind = 'scm.pull_request'
                GROUP BY r.period, r.workspace_id
                UNION ALL
                SELECT p.period, 'REVIEWED_PEOPLE', res.workspace_id, count(DISTINCT res.person_account_id)
                FROM result res
                JOIN periods p ON res.recorded_at >= p.starts AND res.recorded_at < p.ends
                JOIN review v ON v.id = res.review_id AND v.workspace_id = res.workspace_id
                WHERE v."""
            + ReviewRepository.REVIEWED_WORK + " AND res.person_account_id IS NOT NULL AND " + BoardAudience.REVIEW_V
            + "\n" + """
                GROUP BY p.period, res.workspace_id
            )
            SELECT period, figure, count(*) AS workspaces, CAST(sum(n) AS bigint) AS total, max(n) AS largest
            FROM counts
            GROUP BY period, figure
            UNION ALL
            SELECT p.period, 'DISTINCT_PEOPLE', 0, count(DISTINCT res.person_account_id), 0
            FROM result res
            JOIN periods p ON res.recorded_at >= p.starts AND res.recorded_at < p.ends
            JOIN review v ON v.id = res.review_id AND v.workspace_id = res.workspace_id
            WHERE v.""" + ReviewRepository.REVIEWED_WORK + " AND res.person_account_id IS NOT NULL AND "
            + BoardAudience.REVIEW_V + "\n" + """
            GROUP BY p.period
            """)
    List<Count> count(@Param("from") LocalDateTime from, @Param("through") LocalDateTime through);

    /** {@code figure} is a name of {@code Reviews.Figure}. */
    record Count(String period, String figure, long workspaces, long total, long largest) {}
}
