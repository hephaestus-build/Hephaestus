package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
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
    // person's AI choice is private (ADR 0125 decision 1), so a job that it stopped reads as one without a model. A
    // job that an erasure stopped reads as one whose review ended.
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot(
          j.id,j.status,j.attempt,j.processingStatus,j.availableAt,j.startedAt,j.completedAt,
          j.exitCode,
          CASE WHEN j.cancellationReason IN (
              de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason.MEMBER_AI_DECLINED,
              de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason.MODEL_UNAVAILABLE)
            THEN 'No review model was available for this work.'
            WHEN j.cancellationReason = de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason.PERSON_DATA_ERASED
            THEN 'Its review was cancelled or has ended.' ELSE j.errorMessage END,
          j.traceId)
        FROM ReviewJob j WHERE j.workspaceId=:workspaceId AND j.reviewId=:reviewId
        ORDER BY j.availableAt,j.id
        """)
    List<ReviewJobSnapshot> snapshots(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    @Query(value = """
        SELECT id FROM review_job WHERE workspace_id=:workspaceId AND review_id=:reviewId
          AND status NOT IN ('QUEUED','RUNNING') AND processing_status IN ('NONE','PENDING')
        """, nativeQuery = true)
    Set<UUID> unsettledJobIds(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /**
     * The last claim of each review's current composition run, whether or not it called a model. Its attempt is numbered
     * as the ledger numbers a job's attempts.
     */
    @Query(value = """
        SELECT j.review_id, j.id, r.lease_epoch - 1
          FROM review_job j
          JOIN agent_run r ON r.id = j.run_id AND r.workspace_id = j.workspace_id
         WHERE j.workspace_id = :workspaceId AND j.review_id = ANY(:reviewIds)
           AND r.kind = 'REVIEW_COMPOSE' AND r.started_at IS NOT NULL
        """, nativeQuery = true)
    List<CompositionClaim> compositionClaims(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

    record CompositionClaim(UUID reviewId, UUID jobId, int attempt) {}

    default QueueCounts queueCounts(long workspaceId, Instant asOf) {
        return queueCountsAt(workspaceId, asOf, asOf.minusSeconds(3600), asOf.minusSeconds(86400));
    }

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository$QueueCounts(
          COALESCE(SUM(CASE WHEN j.status='RUNNING' THEN 1L ELSE 0L END),0L),
          COALESCE(SUM(CASE WHEN j.status='QUEUED' AND (j.holdReason IS NULL OR j.holdReason<>'BUDGET') THEN 1L ELSE 0L END),0L),
          COALESCE(SUM(CASE WHEN j.status='QUEUED' AND j.holdReason='BUDGET' THEN 1L ELSE 0L END),0L),
          COALESCE(SUM(CASE WHEN j.completedAt>=:hour AND j.completedAt<=:asOf THEN 1L ELSE 0L END),0L),
          COALESCE(SUM(CASE WHEN j.completedAt>=:day AND j.completedAt<=:asOf THEN 1L ELSE 0L END),0L))
        FROM ReviewJob j WHERE j.workspaceId=:workspaceId
        """)
    QueueCounts queueCountsAt(
            @Param("workspaceId") long workspaceId,
            @Param("asOf") Instant asOf,
            @Param("hour") Instant hour,
            @Param("day") Instant day);

    /** When the longest waiting job of {@code reviewIds} became available, waiting as {@link #queueCountsAt} counts. */
    @Query("""
        SELECT MIN(j.availableAt) FROM ReviewJob j WHERE j.workspaceId=:workspaceId AND j.reviewId IN :reviewIds
          AND j.status='QUEUED' AND (j.holdReason IS NULL OR j.holdReason<>'BUDGET')
        """)
    @Nullable
    Instant oldestWait(@Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository$TimingJob(
          j.reviewId,j.status,j.attempt,j.availableAt,j.startedAt,j.executionStartedAt,j.completedAt,j.holdReason)
        FROM ReviewJob j WHERE j.workspaceId=:workspaceId AND j.reviewId IN :reviewIds
        ORDER BY j.availableAt,j.id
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
            UUID reviewId,
            ReviewJobStatus status,
            int attempt,
            Instant availableAt,
            @Nullable Instant startedAt,
            @Nullable Instant executionStartedAt,
            @Nullable Instant completedAt,
            @Nullable String holdReason) {}

    record QueueCounts(long running, long waiting, long held, long hour, long day) {}
}
