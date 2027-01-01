package de.tum.cit.aet.hephaestus.reviews.problem;

import de.tum.cit.aet.hephaestus.reviews.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;

@RawObservationAccess
@NamedInterface(name = "problem", propagate = false)
public interface FindingRepository extends JpaRepository<Finding, UUID> {
    /** The problems that each of the results saw, in the order of the result. */
    @Query("""
        SELECT s FROM Finding s
        WHERE s.workspaceId = :workspaceId AND s.resultId IN :resultIds AND s.problemId IS NOT NULL
        ORDER BY s.resultId, s.position
        """)
    List<Finding> findSeen(@Param("workspaceId") long workspaceId, @Param("resultIds") Collection<UUID> resultIds);

    /** All findings, including those without a problem. */
    List<Finding> findByWorkspaceIdAndResultIdIn(long workspaceId, Collection<UUID> resultIds);

    List<Finding> findByWorkspaceIdAndProblemIdIn(long workspaceId, Collection<UUID> problemIds);

    /**
     * Each finding of the problems with what places it among the others: the revision and the workflow of its result,
     * and the order of that result's review. A result that carries an active Incorrect mark says nothing about a
     * problem, so its findings are left out.
     */
    @Query(value = """
        SELECT s.problem_id AS "problemId", s.result_id AS "resultId", s.seen AS "seen",
               r.revision AS "revision", r.workflow_key AS "workflowKey",
               v.ordered_at AS "orderedAt", r.recorded_at AS "recordedAt", v.id AS "reviewId"
        FROM\s""" + ProblemHistory.ROWS + """
        s
        JOIN result r ON r.id = s.result_id AND r.workspace_id = s.workspace_id
        JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
        WHERE s.workspace_id = :workspaceId AND s.problem_id IN (:problemIds)
          AND NOT EXISTS (SELECT 1 FROM result_mark m WHERE m.workspace_id = r.workspace_id AND m.result_id = r.id
            AND m.kind = 'INCORRECT' AND m.removed_at IS NULL)
        """, nativeQuery = true)
    List<Placed> findPlaced(@Param("workspaceId") long workspaceId, @Param("problemIds") Collection<UUID> problemIds);

    /**
     * What the next result said about each problem that result {@code prior} saw: the first later finding of the
     * problem, by the order of the reviews. Only a result of an item review that today's routes show counts.
     */
    @Query(value = """
        SELECT DISTINCT ON (s.problem_id) s.problem_id AS "problemId", s.result_id AS "resultId", s.seen AS "seen",
               r.revision AS "revision", v.base_version AS "baseVersion", r.recorded_at AS "recordedAt"
        FROM finding p
        JOIN result pr ON pr.id = p.result_id AND pr.workspace_id = p.workspace_id
        JOIN review pv ON pv.id = pr.review_id AND pv.workspace_id = pr.workspace_id
        JOIN\s""" + ProblemHistory.ROWS + """
        s ON s.workspace_id = p.workspace_id AND s.problem_id = p.problem_id AND s.result_id <> p.result_id
        JOIN result r ON r.id = s.result_id AND r.workspace_id = s.workspace_id
        JOIN review v ON (v.workspace_id, v.id, v.item_id, v.item_kind, v.item_version)
          = (r.workspace_id, r.review_id, r.item_id, r.item_kind, r.revision)
        WHERE p.workspace_id = :workspaceId AND p.result_id = :prior AND p.problem_id IS NOT NULL
          AND (v.ordered_at, r.recorded_at, v.id::text) > (pv.ordered_at, pr.recorded_at, pv.id::text)
          AND v.kind = 'ITEM' AND\s""" + BoardAudience.RESULT + """
        ORDER BY s.problem_id, v.ordered_at, r.recorded_at, v.id::text
        """, nativeQuery = true)
    List<FollowUp> findFollowUps(@Param("workspaceId") long workspaceId, @Param("prior") UUID prior);

    /** Clears the words of every finding of these results. The database refuses it for a result that no upgrade migrated. */
    @Modifying
    @Query(value = """
        UPDATE finding SET statement = NULL, explanation = NULL, basis = NULL, next_step = NULL
        WHERE workspace_id = :workspaceId AND result_id = ANY(CAST(:resultIds AS uuid[]))
        """, nativeQuery = true)
    void clearWords(@Param("workspaceId") long workspaceId, @Param("resultIds") UUID[] resultIds);

    interface FollowUp {
        UUID getProblemId();

        UUID getResultId();

        boolean getSeen();

        @Nullable
        String getRevision();

        @Nullable
        String getBaseVersion();

        Instant getRecordedAt();
    }

    interface Placed {
        UUID getProblemId();

        UUID getResultId();

        boolean getSeen();

        @Nullable
        String getRevision();

        @Nullable
        String getWorkflowKey();

        Instant getOrderedAt();

        Instant getRecordedAt();

        UUID getReviewId();
    }
}
