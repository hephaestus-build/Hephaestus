package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Explicit, job-scoped access only: no listing, so no queue or admin read can carry a payload. */
public interface ReviewCompositionBasisRepository extends Repository<ReviewCompositionBasis, UUID> {

    ReviewCompositionBasis save(ReviewCompositionBasis basis);

    Optional<ReviewCompositionBasis> findByWorkspaceIdAndJobId(long workspaceId, UUID jobId);

    /** The tool trace of a job's compositions, as JSON text. */
    @Query(value = """
        SELECT CAST(tools AS text) FROM review_composition_basis WHERE workspace_id = :workspaceId AND job_id = :jobId
        """, nativeQuery = true)
    Optional<String> findTrace(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId);

    @Modifying
    @Query("DELETE FROM ReviewCompositionBasis b WHERE b.workspaceId = :workspaceId AND b.jobId = :jobId")
    int deleteForJob(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId);

    /**
     * Deletes the inputs of the review's settled jobs, which copy the reviewed work. A job that measured its
     * results deletes its own; one that ended without them, such as a cancelled job, leaves them.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        DELETE FROM review_composition_basis b USING review_job j
         WHERE b.workspace_id = :workspaceId AND j.workspace_id = b.workspace_id AND j.id = b.job_id
           AND j.review_id = :reviewId AND j.status IN ('COMPLETED', 'FAILED', 'TIMED_OUT', 'CANCELLED')
           AND j.processing_status IN ('DONE', 'FAILED')
        """, nativeQuery = true)
    int deleteOfSettledJobs(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /**
     * Removes expired capsules and ended recovery inputs. Pending delivery and a tool trace retain the capsule
     * within its ordinary expiry; neither extends that expiry.
     */
    @WorkspaceAgnostic("Cross-workspace retention sweep over job-scoped rows")
    @Modifying
    @Query(value = """
        DELETE FROM review_composition_basis WHERE job_id IN (
          SELECT b.job_id FROM review_composition_basis b
          JOIN review_job j ON j.workspace_id = b.workspace_id AND j.id = b.job_id
          WHERE b.expires_at < :now OR (j.status NOT IN ('QUEUED', 'RUNNING') AND jsonb_array_length(b.tools) = 0
            AND NOT EXISTS(SELECT 1 FROM feedback f WHERE f.workspace_id=j.workspace_id AND f.review_id=j.review_id
              AND f.destination='ON_WORK' AND f.state IN ('READY','AWAITING_APPROVAL','DELIVERED','UNCONFIRMED')
              AND NOT jsonb_exists(f.composition,'stop')))
          LIMIT :limit)
        """, nativeQuery = true)
    int deleteUnusable(@Param("now") Instant now, @Param("limit") int limit);
}
