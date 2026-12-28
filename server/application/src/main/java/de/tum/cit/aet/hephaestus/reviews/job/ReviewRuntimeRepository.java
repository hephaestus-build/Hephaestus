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
          j.exitCode,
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
            @Nullable Integer exitCode,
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

    /** @param heldRuns the workspace's queued runs that wait for its budget */
    default QueueCounts queueCounts(long workspaceId, Instant asOf, UUID[] heldRuns) {
        return queueCountsAt(workspaceId, asOf, asOf.minusSeconds(3600), asOf.minusSeconds(86400), heldRuns);
    }

    @Query(value = """
        SELECT count(*) FILTER (WHERE j.status='RUNNING'),
          count(*) FILTER (WHERE j.status='QUEUED' AND j.run_id NOT IN (SELECT unnest(CAST(:heldRuns AS uuid[])))),
          count(*) FILTER (WHERE j.status='QUEUED' AND (j.run_id IN (SELECT unnest(CAST(:heldRuns AS uuid[])))) IS TRUE),
          count(*) FILTER (WHERE j.completed_at>=:hour AND j.completed_at<=:asOf),
          count(*) FILTER (WHERE j.completed_at>=:day AND j.completed_at<=:asOf)
        FROM review_job j WHERE j.workspace_id=:workspaceId
        """, nativeQuery = true)
    QueueCounts queueCountsAt(
            @Param("workspaceId") long workspaceId,
            @Param("asOf") Instant asOf,
            @Param("hour") Instant hour,
            @Param("day") Instant day,
            @Param("heldRuns") UUID[] heldRuns);

    /** The runs of the jobs of {@code reviewIds} that wait, as {@link #queueCountsAt} counts them. */
    @Query(value = """
        SELECT j.run_id FROM review_job j
         WHERE j.workspace_id=:workspaceId AND j.review_id=ANY(CAST(:reviewIds AS uuid[]))
           AND j.status='QUEUED' AND j.run_id NOT IN (SELECT unnest(CAST(:heldRuns AS uuid[])))
        """, nativeQuery = true)
    List<UUID> waitingRuns(
            @Param("workspaceId") long workspaceId,
            @Param("reviewIds") UUID[] reviewIds,
            @Param("heldRuns") UUID[] heldRuns);

    /** The runs of the jobs of {@code reviewIds} that wait or run. */
    @Query(value = """
        SELECT j.run_id FROM review_job j
         WHERE j.workspace_id=:workspaceId AND j.review_id=ANY(CAST(:reviewIds AS uuid[]))
           AND j.status IN ('QUEUED','RUNNING')
        """, nativeQuery = true)
    List<UUID> openRuns(@Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

    /** The jobs of these runs that still wait or run: one can end after its run was read. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository$QueuedJob(
          j.id,j.reviewId,j.runId,j.status,j.input)
        FROM ReviewJob j WHERE j.workspaceId=:workspaceId AND j.runId IN :runIds AND j.status IN ('QUEUED','RUNNING')
        """)
    List<QueuedJob> jobsOfRuns(@Param("workspaceId") long workspaceId, @Param("runIds") Collection<UUID> runIds);

    record QueuedJob(UUID id, UUID reviewId, UUID runId, ReviewJobStatus status, ReviewJobInput input) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository$TimingJob(
          j.id,j.reviewId,j.runId,j.status,j.startedAt,j.executionStartedAt,j.completedAt)
        FROM ReviewJob j WHERE j.workspaceId=:workspaceId AND j.reviewId IN :reviewIds
        """)
    List<TimingJob> timingJobs(@Param("workspaceId") long workspaceId, @Param("reviewIds") List<UUID> reviewIds);

    /** Each review's jobs counted by status, for many reviews in one read. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository$ReviewJobStateCount(
          j.reviewId,j.status,COUNT(j))
        FROM ReviewJob j WHERE j.workspaceId=:workspaceId AND j.reviewId IN :reviewIds GROUP BY j.reviewId,j.status
        """)
    List<ReviewJobStateCount> jobCounts(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    record ReviewJobStateCount(UUID reviewId, ReviewJobStatus status, long count) {}

    /** The jobs of the given reviews, each with its review, in one read. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository$JobOfReview(j.id,j.reviewId)
        FROM ReviewJob j WHERE j.workspaceId=:workspaceId AND j.reviewId IN :reviewIds
        """)
    List<JobOfReview> jobsOf(@Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    record JobOfReview(UUID jobId, UUID reviewId) {}

    record TimingJob(
            UUID id,
            UUID reviewId,
            UUID runId,
            ReviewJobStatus status,
            @Nullable Instant startedAt,
            @Nullable Instant executionStartedAt,
            @Nullable Instant completedAt) {}

    record QueueCounts(long running, long waiting, long held, long hour, long day) {}
}
