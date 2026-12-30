package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
@Transactional(readOnly = true)
public interface ReviewRuntimeRepository extends Repository<ReviewJob, UUID> {
    // Runtime reads must not hydrate the capture, input, config snapshot, or output JSON. Staff read these rows, and a
    // person's AI choice is private (ADR 0125 decision 1), so a job that it stopped reads as one without a model.
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository$JobRow(
          j.id,j.runId,j.status,j.processingStatus,j.startedAt,j.completedAt,
          CASE WHEN j.cancellationReason IN (
              de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason.MEMBER_AI_DECLINED,
              de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason.MODEL_UNAVAILABLE)
            THEN 'No review model was available for this work.' ELSE j.errorMessage END,
          j.traceId)
        FROM ReviewJob j WHERE j.workspaceId=:workspaceId AND j.reviewId=:reviewId
        """)
    List<JobRow> jobRows(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    @Query(value = """
            SELECT issue->>'reference' AS reference, issue->>'reason' AS reason
              FROM review_job j CROSS JOIN LATERAL jsonb_array_elements(j.capture->'unreadIssues') issue
             WHERE j.workspace_id=:workspaceId AND j.review_id=:reviewId
               AND (j.capture->>'copiesExpireAt' IS NULL OR CAST(j.capture->>'copiesExpireAt' AS timestamptz) > now())
             ORDER BY j.id, reference
            """, nativeQuery = true)
    List<IssueRow> unreadIssues(long workspaceId, UUID reviewId);

    interface IssueRow {
        String getReference();

        String getReason();
    }

    /** A job as staff read it, without what its run says. */
    record JobRow(
            UUID id,
            UUID runId,
            ReviewJobStatus status,
            ProcessingStatus processingStatus,
            @Nullable Instant startedAt,
            @Nullable Instant completedAt,
            @Nullable String errorMessage,
            String traceId) {}

    @Query(value = """
        SELECT id FROM review_job WHERE workspace_id=:workspaceId AND review_id=:reviewId
          AND status NOT IN ('QUEUED','RUNNING') AND processing_status IN ('NONE','PENDING')
        """, nativeQuery = true)
    Set<UUID> unsettledJobIds(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** The jobs of these reviews, each with its current run. */
    @Query(value = """
        SELECT review_id, id, run_id FROM review_job
         WHERE workspace_id = :workspaceId AND review_id = ANY(CAST(:reviewIds AS uuid[]))
        """, nativeQuery = true)
    List<RunOfJob> currentRuns(@Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

    record RunOfJob(UUID reviewId, UUID jobId, UUID runId) {}

    /** Each review's jobs counted by status, for many reviews in one read. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository$ReviewJobStateCount(
          j.reviewId,j.status,COUNT(j))
        FROM ReviewJob j WHERE j.workspaceId=:workspaceId AND j.reviewId IN :reviewIds GROUP BY j.reviewId,j.status
        """)
    List<ReviewJobStateCount> jobCounts(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    record ReviewJobStateCount(UUID reviewId, ReviewJobStatus status, long count) {}
}
