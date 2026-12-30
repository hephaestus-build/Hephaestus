package de.tum.cit.aet.hephaestus.reviews.job;


import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ReviewJobRepository extends JpaRepository<ReviewJob, UUID> {

    interface FeedbackReaderOutcome {
        long getAccountId();

        String getPlace();

        String getOutcome();
    }

    @NativeQuery("""
        SELECT DISTINCT CAST(o.value->>'person' AS bigint) AS "accountId",
          o.value->>'place' AS place, o.value->>'outcome' AS outcome
        FROM review_job j CROSS JOIN LATERAL jsonb_each(
            CASE WHEN jsonb_typeof(j.capture->'feedbackOutcomes')='object' THEN j.capture->'feedbackOutcomes' END) o
        WHERE j.workspace_id=:workspaceId AND j.review_id=:reviewId
          AND (CAST(:accountId AS bigint) IS NULL OR CAST(o.value->>'person' AS bigint)=:accountId)
          AND o.value->>'outcome' IN ('WRITTEN','NOTHING_TO_SAY','FAILED','WITHHELD')
        """)
    List<FeedbackReaderOutcome> feedbackReaderOutcomes(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("accountId") @Nullable Long accountId);

    @Query(
            "SELECT j.id FROM ReviewJob j WHERE j.reviewId=:reviewId AND j.workspaceId=:workspaceId AND j.status IN :statuses")
    Optional<UUID> findActiveId(
            @Param("reviewId") UUID reviewId,
            @Param("workspaceId") long workspaceId,
            @Param("statuses") Collection<ReviewJobStatus> statuses);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReviewJob j WHERE j.workspaceId = :workspaceId")
    int deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @Query("SELECT j FROM ReviewJob j  WHERE j.id = :id AND j.workspaceId = :workspaceId")
    Optional<ReviewJob> findByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    /** The source summary that each job retains, read without the rest of its capture, input and output. */
    @Query(value = """
        SELECT j.id,j.review_id AS "reviewId",CAST(j.capture->'sourceSummary' AS text) AS summary
        FROM review_job j WHERE j.workspace_id=:workspaceId AND j.id IN (:ids)
        """, nativeQuery = true)
    List<SourceSummary> findSourceSummaries(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    interface SourceSummary {
        UUID getId();

        UUID getReviewId();

        /** The source summary as JSON text, or {@code null} when the job retains none. */
        @Nullable
        String getSummary();
    }

    /** A job blocks a purge until it ends and settlement marks it DONE or FAILED. */
    @Query("SELECT CASE WHEN COUNT(j) > 0 THEN true ELSE false END FROM ReviewJob j "
            + "WHERE j.workspaceId = :workspaceId AND ("
            + "j.status IN ("
            + "de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus.QUEUED, "
            + "de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus.RUNNING) OR "
            + "j.processingStatus IN ("
            + "de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus.NONE, "
            + "de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus.PENDING))")
    boolean existsPurgeBlockingWork(@Param("workspaceId") Long workspaceId);

    /**
     * The practices of a job: each one is a session of the measurement with one model call in flight. A historical job
     * with no recorded assignments counts as one.
     */
    String PRACTICES = """
        CASE WHEN jsonb_typeof(j.input->'assignments')='array'
             THEN GREATEST(1, jsonb_array_length(j.input->'assignments')) ELSE 1 END""";

    interface StoppedCallCount {
        String getKind();

        String getReason();

        long getCalls();
    }

    @Query(
            value = "SELECT kind, reason, calls FROM public.close_review_steps(:workspaceId, :jobId)",
            nativeQuery = true)
    List<StoppedCallCount> closeCalls(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId);

    /**
     * Unfenced by the run: a requester's cancel ends whichever attempt runs, and its run with it.
     *
     * @return rows updated (0 or 1)
     */
    @WorkspaceAgnostic("ID-based cancel; job ID from worker-local drain or user-scoped admin call")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE ReviewJob j SET j.status = de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus.CANCELLED, "
            + "j.completedAt = :now, j.errorMessage = :error, j.cancellationReason = :reason "
            + "WHERE j.id = :id AND j.status IN :fromStatuses")
    int transitionToCancelled(
            @Param("id") UUID id,
            @Param("now") Instant now,
            @Param("error") @Nullable String error,
            @Param("reason") ReviewJobCancellationReason reason,
            @Param("fromStatuses") Collection<ReviewJobStatus> fromStatuses);

    /** The caller bound the workspace: the steps show no row without it. */
    @Query("SELECT DISTINCT j.reviewId FROM ReviewJob j"
            + " WHERE j.workspaceId = :workspaceId AND j.reviewId IN :reviewIds AND (j.output IS NOT NULL"
            + " OR j.outcome IS NOT NULL"
            + " OR function('jsonb_exists',j.capture,'unreadIssues') = true"
            + " OR EXISTS (SELECT 1 FROM ReviewStep s"
            + " WHERE s.workspaceId = j.workspaceId AND s.jobId = j.id AND s.content IS NOT NULL))")
    List<UUID> findReviewsHoldingOutput(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    /**
     * Clears the output that can quote work that is gone, with the outcome beside it. The
     * capture receipt stays for admission replay. It leaves the persistence context alone, because an erasure still
     * writes entities of its own.
     */
    @Modifying(flushAutomatically = true)
    @Query(
            value = "UPDATE review_job SET capture = capture - 'unreadIssues',"
                    + " output = NULL, outcome = NULL"
                    + " WHERE workspace_id = :workspaceId"
                    + " AND review_id = ANY(CAST(:reviewIds AS uuid[]))"
                    + " AND (output IS NOT NULL OR outcome IS NOT NULL"
                    + " OR capture->'unreadIssues' IS NOT NULL)"
                    + " AND processing_status IN ('DONE','FAILED')",
            nativeQuery = true)
    int clearSettledOutputs(@Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

    /**
     * Deletes the contents of the steps of these reviews, and leaves the steps. A job that can still go on keeps them.
     *
     * @return the steps cleared
     */
    @Query(value = """
        SELECT public.clear_review_steps(:workspaceId, ARRAY(SELECT j.id FROM review_job j
          WHERE j.workspace_id=:workspaceId AND j.review_id=ANY(CAST(:reviewIds AS uuid[]))
            AND (j.admission_digest IS NOT NULL OR j.status NOT IN ('QUEUED','RUNNING'))), CAST(NULL AS uuid))
        """, nativeQuery = true)
    long clearSteps(@Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

    /**
     * Deletes the contents of the steps of jobs that ended before {@code cutoff}, of ended jobs whose copy of the work
     * has no complete receipt, and of steps of open jobs that began before {@code cutoff} on a copy that expired.
     *
     * @return the steps cleared
     */
    @WorkspaceAgnostic("Cross-workspace retention batch; caller is @WorkspaceAgnostic retention service")
    @Query(value = "SELECT public.expire_review_steps(:cutoff, :batchSize)", nativeQuery = true)
    long expireSteps(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    /** Settlement reads the capture and the outcome, so only a settled job loses them. */
    @WorkspaceAgnostic("Cross-workspace retention batch; caller is @WorkspaceAgnostic retention service")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE review_job SET capture = NULL, output = NULL, outcome = NULL WHERE id IN ("
                    + "  SELECT id FROM review_job "
                    + "  WHERE status IN ('COMPLETED','FAILED','TIMED_OUT','CANCELLED') "
                    + "  AND completed_at < :cutoff "
                    + "  AND processing_status IN ('DONE','FAILED') "
                    + "  AND (capture IS NOT NULL OR output IS NOT NULL OR outcome IS NOT NULL) "
                    + "  LIMIT :batchSize"
                    + ")",
            nativeQuery = true)
    int stripTerminalPayloads(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    @WorkspaceAgnostic("Cross-workspace retention batch; caller is @WorkspaceAgnostic retention service")
    // A list result runs as a query, which neither flushes nor clears; Hibernate flushes before a native statement.
    @Query(
            value = "DELETE FROM review_job WHERE id IN (" + "  SELECT j.id FROM review_job j "
                    + "  WHERE j.status IN ('COMPLETED','FAILED','TIMED_OUT','CANCELLED') "
                    + "  AND j.completed_at < :cutoff "
                    + "  AND j.processing_status IN ('DONE','FAILED') "
                    + "  LIMIT :batchSize"
                    + ") RETURNING run_id AS \"runId\", handed_off_run_id AS \"handedOffRunId\"",
            nativeQuery = true)
    List<DeletedJob> deleteUnreferencedTerminalRowsOlderThan(
            @Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    /** A deleted job's runs, which retention deletes in the same transaction. */
    interface DeletedJob {
        UUID getRunId();

        @Nullable
        UUID getHandedOffRunId();

        default List<UUID> runs() {
            UUID handedOff = getHandedOffRunId();
            return handedOff == null ? List.of(getRunId()) : List.of(getRunId(), handedOff);
        }
    }

    String NOT_ADMITTED = "j.admissionDigest IS NULL";

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM ReviewJob j WHERE j.id = :id AND j.workspaceId = :workspaceId")
    Optional<ReviewJob> findByIdAndWorkspaceIdForUpdate(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Locks the running job of the attempt without reading its frozen program; empty when the attempt lost it. */
    @NativeQuery("""
        SELECT id FROM review_job WHERE id=:id AND workspace_id=:workspaceId AND status='RUNNING'
          AND attempt=:attempt FOR NO KEY UPDATE
        """)
    Optional<UUID> lockRunningAttempt(
            @Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("attempt") int attempt);
}
