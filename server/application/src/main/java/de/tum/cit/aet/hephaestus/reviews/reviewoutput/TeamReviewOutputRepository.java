package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** What the member routes of a team review read beyond the review: its observations and its comparison. */
interface TeamReviewOutputRepository extends Repository<Result, UUID> {
    String PAIRS = """
        SELECT s.id AS "resultId", s.recorded_at AS "recordedAt" FROM review_item m
        JOIN result s ON s.review_id=m.review_id AND s.practice_id=m.practice_id AND s.item_id=m.item_id AND s.workspace_id = m.workspace_id
        WHERE m.workspace_id = :workspaceId AND m.review_id = :reviewId
        """;

    String VISIBLE = PAIRS + " AND m.practice_id = ANY(CAST(:enabled AS bigint[]))";
    String NEWEST_FIRST = " ORDER BY s.recorded_at DESC, s.id DESC LIMIT :limit";

    /** The observation of a pair of the review, its own. */
    interface PairResult {
        UUID getResultId();

        Instant getRecordedAt();
    }

    @Query(value = PAIRS + NEWEST_FIRST, nativeQuery = true)
    List<PairResult> findFirst(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("limit") int limit);

    @Query(value = VISIBLE + NEWEST_FIRST, nativeQuery = true)
    List<PairResult> findVisible(long workspaceId, UUID reviewId, Long[] enabled, int limit);

    @Query(value = VISIBLE + " AND (s.recorded_at, s.id) < (:recordedAt, :resultId)" + NEWEST_FIRST, nativeQuery = true)
    List<PairResult> findAfter(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("enabled") Long[] enabled,
            @Param("recordedAt") Instant recordedAt,
            @Param("resultId") UUID resultId,
            @Param("limit") int limit);

    /**
     * The baseline of a review (ADR 0167 decision 6): the newest earlier closed review of the same item, setup and team,
     * a trial aside. A review row stays when the results of an ended version are deleted, so this names it also then.
     */
    @Query(value = """
        SELECT r.id FROM review current
        JOIN review r ON r.workspace_id = current.workspace_id AND r.item_id = current.item_id
          AND r.setup_id IS NOT DISTINCT FROM current.setup_id
          AND r.audience_team_id IS NOT DISTINCT FROM current.audience_team_id
          AND (r.ordered_at, r.created_at, r.id) < (current.ordered_at, current.created_at, current.id)
        WHERE current.workspace_id = :workspaceId AND current.id = :reviewId
          AND r.kind = 'ITEM' AND r.completed_at IS NOT NULL
        ORDER BY r.ordered_at DESC, r.created_at DESC, r.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<UUID> findBaseline(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** A problem change that admission recorded between one of {@code resultIds} and one of {@code priorIds}. */
    interface Change {
        UUID getResultId();

        UUID getPriorResultId();

        @Nullable
        UUID getProblemId();

        @Nullable
        UUID getPriorProblemId();

        String getComparison();

        long getCurrentVersion();

        long getPriorVersion();

        boolean getMethodChanged();
    }

    @Query(value = """
        SELECT l.result_id AS "resultId", l.prior_result_id AS "priorResultId", l.problem_id AS "problemId",
          l.prior_problem_id AS "priorProblemId", l.comparison AS "comparison",
          n.practice_version_id AS "currentVersion", p.practice_version_id AS "priorVersion",
          (nm.method->>'modelDigest' IS DISTINCT FROM pm.method->>'modelDigest'
            OR nm.method->>'epoch' IS DISTINCT FROM pm.method->>'epoch') AS "methodChanged"
        FROM problem_lineage l
        JOIN result n ON n.workspace_id = l.workspace_id AND n.id = l.result_id
        JOIN result p ON p.workspace_id = l.workspace_id AND p.id = l.prior_result_id
        JOIN review_practice nm ON nm.workspace_id = n.workspace_id AND nm.review_id = n.review_id
          AND nm.practice_id = n.practice_id
        JOIN review_practice pm ON pm.workspace_id = p.workspace_id AND pm.review_id = p.review_id
          AND pm.practice_id = p.practice_id
        WHERE l.workspace_id = :workspaceId AND l.result_id IN (:resultIds) AND l.prior_result_id IN (:priorIds)
        ORDER BY l.result_id, l.id
        """, nativeQuery = true)
    List<Change> findChanges(
            @Param("workspaceId") long workspaceId,
            @Param("resultIds") Collection<UUID> resultIds,
            @Param("priorIds") Collection<UUID> priorIds);
}
