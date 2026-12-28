package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures.Delivered;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The count of delivered feedback for the public usage page. The trial and the team filter live on the review. */
interface DeliveredFeedbackRepository extends Repository<Feedback, UUID> {

    /**
     * The feedback delivered in each half-year from {@code from} through the half-year that starts at {@code through},
     * from event time in UTC, with the number of workspaces that add to it and the largest part of one workspace.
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
            counts AS (
                SELECT p.period, f.workspace_id, count(*) AS n
                FROM feedback f
                JOIN periods p ON f.delivered_at >= p.starts AND f.delivered_at < p.ends
                JOIN review v ON v.id = f.review_id AND v.workspace_id = f.workspace_id
                WHERE v.""" + ReviewRepository.REVIEWED_WORK + " AND f.state = 'DELIVERED' AND " + BoardAudience.REVIEW_V
            + "\n" + """
                GROUP BY p.period, f.workspace_id
            )
            SELECT period, count(*) AS workspaces, CAST(sum(n) AS bigint) AS total, max(n) AS largest
            FROM counts
            GROUP BY period
            """)
    List<Delivered> count(@Param("from") LocalDateTime from, @Param("through") LocalDateTime through);
}
