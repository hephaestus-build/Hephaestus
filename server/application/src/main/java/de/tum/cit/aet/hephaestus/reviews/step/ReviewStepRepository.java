package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Each call needs the workspace bound ({@code OwnerScope.ofWorkspaceJob}). Without it, the table shows no row. */
interface ReviewStepRepository extends Repository<ReviewStep, UUID> {

    /** The path admission kept for this result, within its producing job. Never infer it from step order. */
    @Query(value = """
        SELECT s.id FROM result r
        JOIN review_item m ON m.workspace_id=r.workspace_id AND m.review_id=r.review_id AND m.result_id=r.id
          AND m.practice_id=r.practice_id AND m.item_id=r.item_id
        JOIN review_job j ON j.workspace_id=m.workspace_id AND j.id=m.job_id AND j.review_id=m.review_id
        JOIN review_step s ON s.workspace_id=j.workspace_id AND s.job_id=j.id AND s.path=m.detail->>'stepPath'
        WHERE r.workspace_id=:workspaceId AND r.id=:resultId AND s.status='SUCCEEDED' AND\s""" + BoardAudience.STAFF_RESULT, nativeQuery = true)
    Optional<UUID> decision(long workspaceId, UUID resultId);

    /** The job of an attempt that may still store steps, with its copy of the work. */
    interface OpenJob {
        UUID getId();

        UUID getReviewId();

        UUID getEvidenceCopyId();
    }

    /**
     * Empty once the attempt does not hold the job or sealed it, and while the job has no copy of the work with a
     * receipt: an erasure finds the steps of a person by that receipt.
     */
    @Query(value = """
        SELECT j.id AS "id", j.review_id AS "reviewId", j.evidence_copy_id AS "evidenceCopyId"
        FROM review_job j
        JOIN person_evidence_copy c ON c.id=j.evidence_copy_id AND c.workspace_id=j.workspace_id AND c.job_id=j.id
        WHERE j.workspace_id=:workspaceId AND j.run_id=:runId AND j.attempt=:attempt AND j.status='RUNNING'
          AND j.admission_digest IS NULL AND c.state='READY'
        """, nativeQuery = true)
    Optional<OpenJob> findOpenJob(
            @Param("workspaceId") long workspaceId, @Param("runId") UUID runId, @Param("attempt") int attempt);

    /** A finish waits until the call has its receipt or the reservation rolls back. */
    @Query(value = """
        SELECT s.path FROM review_step s
        JOIN review_job j ON j.id=s.job_id AND j.workspace_id=s.workspace_id AND j.evidence_copy_id=s.evidence_copy_id
        WHERE s.workspace_id=:workspaceId AND s.job_id=:#{#claim.jobId()} AND s.id=:stepId
          AND s.run_id=:#{#claim.runId()} AND s.lease_epoch=:#{#claim.epoch()} AND s.job_attempt=:#{#claim.attempt()}
          AND s.status='RUNNING' AND s.kind='AGENT' AND j.admission_digest IS NULL
        FOR SHARE OF s
        """, nativeQuery = true)
    Optional<String> lockAgentStep(
            @Param("workspaceId") long workspaceId, @Param("claim") Claim claim, @Param("stepId") UUID stepId);

    /** A step without its contents. */
    interface Found {
        UUID getId();

        String getKind();

        String getStatus();

        UUID getEvidenceCopyId();

        UUID getRunId();

        int getLeaseEpoch();

        String getWorkflowDigest();

        String getInputDigest();

        int getLostCalls();
    }

    /** Another call of the path waits here until this one has ended. */
    @Query(value = """
        SELECT id AS "id", kind AS "kind", status AS "status", evidence_copy_id AS "evidenceCopyId", run_id AS "runId",
               lease_epoch AS "leaseEpoch", workflow_digest AS "workflowDigest", input_digest AS "inputDigest",
               lost_calls AS "lostCalls"
        FROM review_step WHERE workspace_id=:workspaceId AND job_id=:jobId AND path=:path FOR UPDATE
        """, nativeQuery = true)
    Optional<Found> lockStep(
            @Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId, @Param("path") String path);

    /** Whether this claim opened the step and did not end it. */
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM review_step
          WHERE workspace_id=:workspaceId AND job_id=:#{#claim.jobId()} AND path=:path AND status='RUNNING'
            AND run_id=:#{#claim.runId()} AND lease_epoch=:#{#claim.epoch()})
        """, nativeQuery = true)
    boolean isOpen(@Param("workspaceId") long workspaceId, @Param("claim") Claim claim, @Param("path") String path);

    interface Success {

        String getKind();

        String getWorkflowDigest();

        boolean getDecision();
    }

    /** The step of this path, if it succeeded in this copy of the work. */
    @Query(value = """
        SELECT kind AS "kind", workflow_digest AS "workflowDigest",
               (content->'output'->'candidate') IS NOT NULL AS "decision"
        FROM review_step
        WHERE workspace_id=:workspaceId AND job_id=:jobId AND evidence_copy_id=:copyId AND status='SUCCEEDED' AND path=:path
        """, nativeQuery = true)
    Optional<Success> findSuccess(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("copyId") UUID copyId,
            @Param("path") String path);

    /** The output as JSON text; empty when its contents are gone. */
    @Query(value = """
        SELECT CAST(content->'output' AS text) FROM review_step
        WHERE workspace_id=:workspaceId AND id=:id AND status='SUCCEEDED' AND content IS NOT NULL
        """, nativeQuery = true)
    Optional<String> findOutput(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    interface Stored {
        long getSteps();

        long getBytes();
    }

    /** What the job stores of one copy of the work, also of contents that are gone. */
    @Query(value = """
        SELECT count(*) AS "steps",
               coalesce(sum(content_bytes),0) AS "bytes" FROM review_step
        WHERE workspace_id=:workspaceId AND job_id=:jobId AND evidence_copy_id=:copyId
        """, nativeQuery = true)
    Stored storedOf(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId, @Param("copyId") UUID copyId);

    /**
     * Counts a claim that lost the step with a model call that has no measurement. The second one ends the step. When a
     * sandbox dies during its call, the gateway ends that call without usage, so an ended call counts too. A late
     * measurement takes its call out, so the ledger is read when the next claim comes to the step.
     */
    @Modifying
    @Query(value = """
        UPDATE review_step s SET lost_calls=s.lost_calls+1,
          status=CASE WHEN s.lost_calls=0 THEN s.status ELSE 'FAILED' END,
          reason=CASE WHEN s.lost_calls=0 THEN s.reason ELSE 'CALL_UNKNOWN' END,
          ended_at=CASE WHEN s.lost_calls=0 THEN s.ended_at ELSE clock_timestamp() END
        WHERE s.workspace_id=:workspaceId AND s.id=:id AND s.status='RUNNING' AND s.kind='AGENT'
          AND EXISTS (
              SELECT 1 FROM llm_usage_event e
              WHERE e.workspace_id=:workspaceId AND e.run_id=s.run_id AND e.lease_epoch=s.lease_epoch
                AND e.review_step_id=s.id AND (e.call_state='OPEN' OR e.measurement_verification='UNVERIFIABLE'))
        """, nativeQuery = true)
    int countLostCall(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    /** The claim of a run that stores the steps of its job. */
    record Claim(UUID jobId, UUID runId, int epoch) {
        public int attempt() {
            return ReviewRunKind.attempt(epoch);
        }
    }

    /**
     * Starts the step for this claim, also again after an earlier claim. It changes nothing when another call of this claim
     * started the step first. The id stays, so the model calls of every claim count for one step.
     */
    @Modifying
    @Query(value = """
        INSERT INTO review_step AS s (id,workspace_id,job_id,path,kind,evidence_copy_id,job_attempt,run_id,lease_epoch,
          workflow_digest,input_digest,lost_calls,status,started_at,content,content_bytes)
        VALUES (:id,:workspaceId,:#{#claim.jobId()},:#{#step.path().value()},:#{#step.kind().name()},:copyId,
          :#{#claim.attempt()},:#{#claim.runId()},:#{#claim.epoch()},:#{#step.workflowDigest()},:#{#step.inputDigest()},0,
          'RUNNING',clock_timestamp(),CAST(:key AS jsonb),coalesce(octet_length(CAST(:key AS text)),0))
        ON CONFLICT (job_id,workspace_id,path) DO UPDATE SET kind=excluded.kind,
          lost_calls=CASE WHEN s.evidence_copy_id=excluded.evidence_copy_id THEN s.lost_calls ELSE 0 END,
          evidence_copy_id=excluded.evidence_copy_id, job_attempt=excluded.job_attempt, run_id=excluded.run_id,
          lease_epoch=excluded.lease_epoch, workflow_digest=excluded.workflow_digest, input_digest=excluded.input_digest,
          status=excluded.status, reason=NULL, started_at=excluded.started_at, ended_at=NULL, content=excluded.content,
          content_bytes=excluded.content_bytes
        WHERE (s.run_id,s.lease_epoch)<>(excluded.run_id,excluded.lease_epoch)
        """, nativeQuery = true)
    int start(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("step") ReviewSteps.Begin step,
            @Param("id") UUID id,
            @Param("copyId") UUID copyId,
            @Param("key") @Nullable String key);

    /** Ends the step of this claim. It matches nothing after another end. */
    @Modifying
    @Query(value = """
        UPDATE review_step SET status=:#{#end.status().name()}, reason=CAST(:#{#end.reason()?.name()} AS text),
          ended_at=clock_timestamp(),
          content_bytes=content_bytes+coalesce(octet_length(CAST(:#{#end.content()} AS text)),0),
          content=CASE WHEN CAST(:#{#end.content()} AS jsonb) IS NULL THEN content
                       ELSE coalesce(content,CAST('{}' AS jsonb)) || CAST(:#{#end.content()} AS jsonb) END
        WHERE workspace_id=:workspaceId AND job_id=:#{#claim.jobId()} AND id=:id AND status='RUNNING'
          AND run_id=:#{#claim.runId()} AND lease_epoch=:#{#claim.epoch()}
        """, nativeQuery = true)
    int finish(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("id") UUID id,
            @Param("end") ReviewSteps.Finish end);

    /** The kind of the step, if this claim ended it in this way. */
    @Query(value = """
        SELECT kind FROM review_step
        WHERE workspace_id=:workspaceId AND job_id=:#{#claim.jobId()} AND id=:id
          AND run_id=:#{#claim.runId()} AND lease_epoch=:#{#claim.epoch()} AND status=:#{#end.status().name()}
          AND reason IS NOT DISTINCT FROM CAST(:#{#end.reason()?.name()} AS text)
          AND content->'output' IS NOT DISTINCT FROM CAST(:#{#end.content()} AS jsonb)->'output'
        """, nativeQuery = true)
    Optional<String> findEnded(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("id") UUID id,
            @Param("end") ReviewSteps.Finish end);

    /** A step as it is stored. {@link ReviewStepQuery} says what of it a reader learns. */
    interface Row {
        UUID getId();

        UUID getJobId();

        String getPath();

        String getKind();

        UUID getEvidenceCopyId();

        int getJobAttempt();

        String getWorkflowDigest();

        String getStatus();

        @Nullable
        String getReason();

        Instant getStartedAt();

        @Nullable
        Instant getEndedAt();

        /** Null in a list of steps, and when the contents are gone. */
        @Nullable
        String getContent();

        boolean getContentStored();

        int getContentBytes();
    }

    /**
     * The steps of a review, in the order in which they began; one step with its contents when {@code id} is not null.
     * A step that still runs in the row, while no attempt holds it any more, ended with its attempt.
     */
    @Query(value = """
        SELECT s.id AS "id", s.job_id AS "jobId", s.path AS "path", s.kind AS "kind",
               s.evidence_copy_id AS "evidenceCopyId", s.job_attempt AS "jobAttempt", s.workflow_digest AS "workflowDigest",
               s.reason AS "reason", s.started_at AS "startedAt", s.ended_at AS "endedAt",
               CASE WHEN s.status<>'RUNNING' THEN s.status
                    WHEN j.status='CANCELLED' THEN 'CANCELLED'
                    WHEN j.status='RUNNING' AND j.run_id=s.run_id AND j.attempt=s.job_attempt
                         AND j.admission_digest IS NULL THEN 'RUNNING'
                    ELSE 'INTERRUPTED' END AS "status",
               CASE WHEN CAST(:id AS uuid) IS NOT NULL THEN CAST(s.content AS text) END AS "content",
               s.content IS NOT NULL AS "contentStored", s.content_bytes AS "contentBytes"
        FROM review_step s
        JOIN review_job j ON j.id=s.job_id AND j.workspace_id=s.workspace_id
        JOIN review r ON r.id=j.review_id AND r.workspace_id=j.workspace_id
        WHERE s.workspace_id=:workspaceId AND r.id=:reviewId AND (CAST(:id AS uuid) IS NULL OR s.id=CAST(:id AS uuid))
        ORDER BY s.started_at, s.id
        """, nativeQuery = true)
    List<Row> findSteps(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("id") @Nullable UUID id);

    /** The practice versions that the review used. */
    @Query(value = """
        SELECT practice_version_id FROM review_practice
        WHERE workspace_id=:workspaceId AND review_id=:reviewId AND practice_version_id IS NOT NULL
        """, nativeQuery = true)
    Set<Long> findPracticeVersions(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** The runs of workflow packages that the review stored, as JSON. */
    @Query(value = """
        SELECT CAST(checks->'invocations' AS text) FROM review WHERE workspace_id=:workspaceId AND id=:reviewId
        """, nativeQuery = true)
    @Nullable
    String findRuns(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);
}
