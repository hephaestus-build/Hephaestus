package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.reviews.checks.ProblemHistory;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RawCheckAccess
@NamedInterface(name = "problem", propagate = false)
@Transactional(readOnly = true)
public interface FindingRepository extends JpaRepository<Finding, UUID> {
    /** The problems that each of the checks saw, in the order of the check. */
    @Query("""
        SELECT s FROM Finding s
        WHERE s.workspaceId = :workspaceId AND s.checkId IN :checkIds AND s.problemId IS NOT NULL
        ORDER BY s.checkId, s.position
        """)
    List<Finding> findSeen(@Param("workspaceId") long workspaceId, @Param("checkIds") Collection<UUID> checkIds);

    List<Finding> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    /** All findings, including those without a problem. */
    List<Finding> findByWorkspaceIdAndCheckIdIn(long workspaceId, Collection<UUID> checkIds);

    List<Finding> findByWorkspaceIdAndProblemIdIn(long workspaceId, Collection<UUID> problemIds);

    /**
     * Each finding of the problems with what places it among the others: the revision and the workflow of its check,
     * and the order of that check's review. A check that carries an active Incorrect mark says nothing about a
     * problem, so its findings are left out.
     */
    @Query(value = """
        SELECT s.problem_id AS "problemId", s.check_id AS "checkId", s.seen AS "seen",
               r.revision AS "revision", r.workflow_key AS "workflowKey",
               v.ordered_at AS "orderedAt", r.recorded_at AS "recordedAt", v.id AS "reviewId"
        FROM\s""" + ProblemHistory.ROWS + """
        s
        JOIN review_check r ON r.id = s.check_id AND r.workspace_id = s.workspace_id
        JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
        WHERE s.workspace_id = :workspaceId AND s.problem_id IN (:problemIds)
          AND NOT EXISTS (SELECT 1 FROM check_mark m WHERE m.workspace_id = r.workspace_id AND m.check_id = r.id
            AND m.kind = 'INCORRECT' AND m.removed_at IS NULL)
        """, nativeQuery = true)
    List<Placed> findPlaced(@Param("workspaceId") long workspaceId, @Param("problemIds") Collection<UUID> problemIds);

    /** Clears the words of every finding of these checks. The database refuses it for a check that no upgrade migrated. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE finding SET statement = NULL, explanation = NULL, basis = NULL, next_step = NULL
        WHERE workspace_id = :workspaceId AND check_id = ANY(CAST(:checkIds AS uuid[]))
        """, nativeQuery = true)
    void clearWords(@Param("workspaceId") long workspaceId, @Param("checkIds") UUID[] checkIds);

    interface Placed {
        UUID getProblemId();

        UUID getCheckId();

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
