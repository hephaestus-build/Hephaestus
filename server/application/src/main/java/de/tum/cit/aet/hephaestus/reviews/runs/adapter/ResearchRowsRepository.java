package de.tum.cit.aet.hephaestus.reviews.runs.adapter;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The review rows of one research export. A check is read only if no board review holds it, and a problem only
 * through such a check that saw it (ADR 0167 decision 3). Checks are not filtered by {@code evidence_version}.
 */
@Transactional(readOnly = true)
interface ResearchRowsRepository extends Repository<ReviewCheck, UUID> {
    String CHECKS =
            "SELECT r.id FROM review_check r WHERE r.workspace_id = :workspaceId AND r.about_account_id = ANY(CAST(:accounts AS bigint[])) AND r.recorded_at >= :from AND r.recorded_at < :to AND "
                    + BoardAudience.CHECK;

    @Query(value = "SELECT count(*) FROM (" + CHECKS + ") x", nativeQuery = true)
    long countChecks(long workspaceId, Long[] accounts, Instant from, Instant to);

    @Query(
            value = """
        SELECT r.id, r.review_id AS reviewId, r.practice_id AS practiceId, r.practice_version_id AS practiceVersionId, r.item_id AS itemId, r.about_account_id AS aboutAccountId,
               r.outcome,\s""" + CheckRepository.SEVERITY + """
                AS severity, r.revision IS NOT NULL AS revisionRecorded, r.facts IS NOT NULL AS coverageRecorded,
               r.recorded_at AS recordedAt,
               """ + CheckRepository.REPLACED_AT + """
                AS replacedAt,
               (SELECT m.kind FROM check_mark m
                 WHERE m.workspace_id = :workspaceId AND m.check_id = r.id AND m.removed_at IS NULL
                 ORDER BY m.created_at DESC, m.id DESC LIMIT 1) AS activeMark
          FROM review_check r
         WHERE r.workspace_id = :workspaceId AND r.id IN (
        """ + CHECKS + """
        )
        """,
            nativeQuery = true)
    List<CheckRow> checks(long workspaceId, Long[] accounts, Instant from, Instant to);

    @Query(value = """
        SELECT s.problem_id AS id, s.check_id AS checkId, s.position, s.severity FROM finding s
         WHERE s.workspace_id = :workspaceId AND s.problem_id IS NOT NULL AND s.check_id IN (
        """ + CHECKS + """
        )
        """, nativeQuery = true)
    List<ProblemRow> problems(long workspaceId, Long[] accounts, Instant from, Instant to);

    @Query(value = """
        SELECT v.id, v.kind, v.origin, v.status, v.ordered_at AS orderedAt, v.completed_at AS completedAt FROM review v
         WHERE v.workspace_id = :workspaceId AND v.id = ANY(CAST(:reviewIds AS uuid[]))
        """, nativeQuery = true)
    List<ReviewRow> reviews(long workspaceId, UUID[] reviewIds);

    @Query(value = """
        SELECT rp.review_id AS reviewId, rp.practice_id AS practiceId, rp.practice_version_id AS practiceVersionId,
               rp.status, rp.reason
          FROM review_practice rp
         WHERE rp.workspace_id = :workspaceId AND rp.review_id = ANY(CAST(:reviewIds AS uuid[]))
        """, nativeQuery = true)
    List<ReviewPracticeRow> reviewPractices(long workspaceId, UUID[] reviewIds);

    interface CheckRow {
        UUID getId();

        UUID getReviewId();

        long getPracticeId();

        @Nullable
        Long getPracticeVersionId();

        long getItemId();

        long getAboutAccountId();

        String getOutcome();

        @Nullable
        String getSeverity();

        boolean getRevisionRecorded();

        boolean getCoverageRecorded();

        Instant getRecordedAt();

        @Nullable
        Instant getReplacedAt();

        @Nullable
        String getActiveMark();
    }

    interface ProblemRow {
        UUID getId();

        UUID getCheckId();

        int getPosition();

        String getSeverity();
    }

    interface ReviewRow {
        UUID getId();

        String getKind();

        String getOrigin();

        String getStatus();

        Instant getOrderedAt();

        @Nullable
        Instant getCompletedAt();
    }

    interface ReviewPracticeRow {
        UUID getReviewId();

        long getPracticeId();

        @Nullable
        Long getPracticeVersionId();

        String getStatus();

        @Nullable
        String getReason();
    }
}
