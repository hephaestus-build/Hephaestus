package de.tum.cit.aet.hephaestus.reviews.step;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Each call needs the workspace bound ({@code OwnerScope.ofWorkspaceJob}). Without it, the table shows no row. */
interface ReviewStepRepository extends Repository<ReviewStep, UUID> {

    /** The job of an attempt that may still store steps, with its copy of the work. */
    interface OpenJob {
        UUID getId();

        UUID getEvidenceCopyId();
    }

    /**
     * Empty once the attempt does not hold the job or sealed it, and while the job has no copy of the work with a
     * receipt: an erasure finds the steps of a person by that receipt.
     */
    @Query(value = """
        SELECT j.id AS "id", j.evidence_copy_id AS "evidenceCopyId"
        FROM review_job j
        JOIN person_evidence_copy c ON c.id=j.evidence_copy_id AND c.workspace_id=j.workspace_id AND c.job_id=j.id
        WHERE j.workspace_id=:workspaceId AND j.run_id=:runId AND j.attempt=:attempt AND j.status='RUNNING'
          AND j.admission_digest IS NULL AND c.state='READY'
        """, nativeQuery = true)
    Optional<OpenJob> findOpenJob(
            @Param("workspaceId") long workspaceId, @Param("runId") UUID runId, @Param("attempt") int attempt);

    /** One try of a path, without its contents. */
    interface Try {
        UUID getId();

        int getTryNumber();

        String getKind();

        String getStatus();

        UUID getEvidenceCopyId();

        UUID getRunId();

        int getLeaseEpoch();

        String getInputDigest();
    }

    @Query(value = """
        SELECT id AS "id", try_number AS "tryNumber", kind AS "kind", status AS "status",
               evidence_copy_id AS "evidenceCopyId", run_id AS "runId", lease_epoch AS "leaseEpoch", input_digest AS "inputDigest"
        FROM review_step WHERE workspace_id=:workspaceId AND job_id=:jobId AND path=:path ORDER BY try_number
        """, nativeQuery = true)
    List<Try> findTries(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId, @Param("path") String path);

    interface Success {
        String getPath();

        String getOutputDigest();
    }

    /** The successes of these paths in one copy, in the order of their paths. */
    @Query(value = """
        SELECT path AS "path", output_digest AS "outputDigest" FROM review_step
        WHERE workspace_id=:workspaceId AND job_id=:jobId AND evidence_copy_id=:copyId AND status='SUCCEEDED'
          AND path=ANY(CAST(:paths AS text[])) ORDER BY path COLLATE "C"
        """, nativeQuery = true)
    List<Success> findSuccesses(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("copyId") UUID copyId,
            @Param("paths") String[] paths);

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

    @Query(value = """
        SELECT count(*) AS "steps", coalesce(sum(content_bytes),0) AS "bytes" FROM review_step
        WHERE workspace_id=:workspaceId AND job_id=:jobId
        """, nativeQuery = true)
    Stored storedOf(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId);

    /** Closes a try whose attempt is gone. */
    @Modifying
    @Query(value = """
        UPDATE review_step SET status='INTERRUPTED', ended_at=clock_timestamp()
        WHERE workspace_id=:workspaceId AND id=:id AND status='RUNNING'
        """, nativeQuery = true)
    int interrupt(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    /** @param content the loop key, or null. A second writer of the path waits here for the first and inserts nothing */
    @Modifying
    @Query(value = """
        INSERT INTO review_step(id,workspace_id,job_id,path,try_number,parent_path,name,kind,evidence_copy_id,
          job_attempt,run_id,lease_epoch,workflow_digest,input_digest,depends_on,status,started_at,content,content_bytes)
        VALUES (:id,:workspaceId,:jobId,:#{#step.path().value()},:tryNumber,CAST(:#{#step.path().parent()} AS text),
          :#{#step.path().name()},:#{#step.kind().name()},:copyId,:attempt,:runId,:epoch,:#{#step.workflowDigest()},
          :inputDigest,CAST(:dependsOn AS text[]),'RUNNING',clock_timestamp(),CAST(:content AS jsonb),:contentBytes)
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    int insert(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("copyId") UUID copyId,
            @Param("runId") UUID runId,
            @Param("epoch") int epoch,
            @Param("attempt") int attempt,
            @Param("tryNumber") int tryNumber,
            @Param("step") ReviewSteps.Begin step,
            @Param("inputDigest") String inputDigest,
            @Param("dependsOn") String[] dependsOn,
            @Param("content") @Nullable String content,
            @Param("contentBytes") int contentBytes);

    /** Ends the try of this claim. It matches nothing after another end. */
    @Modifying
    @Query(value = """
        UPDATE review_step SET status=:status, reason=CAST(:reason AS text), output_digest=CAST(:outputDigest AS text),
          ended_at=clock_timestamp(), content_bytes=content_bytes+:bytes,
          content=CASE WHEN CAST(:content AS jsonb) IS NULL THEN content
                       ELSE coalesce(content,CAST('{}' AS jsonb)) || CAST(:content AS jsonb) END
        WHERE workspace_id=:workspaceId AND job_id=:jobId AND id=:id AND status='RUNNING'
          AND run_id=:runId AND lease_epoch=:epoch
        """, nativeQuery = true)
    int finish(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("id") UUID id,
            @Param("runId") UUID runId,
            @Param("epoch") int epoch,
            @Param("status") String status,
            @Param("reason") @Nullable String reason,
            @Param("outputDigest") @Nullable String outputDigest,
            @Param("content") @Nullable String content,
            @Param("bytes") int bytes);

    /** How a try of this claim ended, and what its kind is. */
    interface End {
        String getKind();

        String getStatus();

        @Nullable
        String getReason();

        @Nullable
        String getOutputDigest();
    }

    @Query(value = """
        SELECT kind AS "kind", status AS "status", reason AS "reason", output_digest AS "outputDigest" FROM review_step
        WHERE workspace_id=:workspaceId AND job_id=:jobId AND id=:id AND run_id=:runId AND lease_epoch=:epoch
        """, nativeQuery = true)
    Optional<End> findEnd(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("id") UUID id,
            @Param("runId") UUID runId,
            @Param("epoch") int epoch);

    /** A step as it is stored. {@link ReviewStepQuery} says what of it a reader learns. */
    interface Row {
        UUID getId();

        UUID getJobId();

        String getPath();

        int getTryNumber();

        @Nullable
        String getParentPath();

        String getName();

        String getKind();

        UUID getEvidenceCopyId();

        int getJobAttempt();

        String getWorkflowDigest();

        @Nullable
        String getOutputDigest();

        String[] getDependsOn();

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

        boolean getPersonal();
    }

    /**
     * The steps of a review, in the order in which they began; one step with its contents when {@code id} is not null.
     * A try that still runs in the row, while no attempt holds it any more, ended with its attempt.
     */
    @Query(value = """
        SELECT s.id AS "id", s.job_id AS "jobId", s.path AS "path", s.try_number AS "tryNumber",
               s.parent_path AS "parentPath", s.name AS "name", s.kind AS "kind", s.evidence_copy_id AS "evidenceCopyId",
               s.job_attempt AS "jobAttempt", s.workflow_digest AS "workflowDigest", s.output_digest AS "outputDigest",
               s.depends_on AS "dependsOn", s.reason AS "reason", s.started_at AS "startedAt", s.ended_at AS "endedAt",
               CASE WHEN s.status<>'RUNNING' THEN s.status
                    WHEN j.status='CANCELLED' THEN 'CANCELLED'
                    WHEN j.status='RUNNING' AND j.run_id=s.run_id AND j.attempt=s.job_attempt
                         AND j.admission_digest IS NULL THEN 'RUNNING'
                    ELSE 'INTERRUPTED' END AS "status",
               CASE WHEN CAST(:id AS uuid) IS NOT NULL THEN CAST(s.content AS text) END AS "content",
               s.content IS NOT NULL AS "contentStored", s.content_bytes AS "contentBytes",
               r.audience='PERSONAL' AS "personal"
        FROM review_step s
        JOIN review_job j ON j.id=s.job_id AND j.workspace_id=s.workspace_id
        JOIN review r ON r.id=j.review_id AND r.workspace_id=j.workspace_id
        WHERE s.workspace_id=:workspaceId AND r.id=:reviewId AND (CAST(:id AS uuid) IS NULL OR s.id=CAST(:id AS uuid))
        ORDER BY s.started_at, s.id
        """, nativeQuery = true)
    List<Row> findSteps(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("id") @Nullable UUID id);
}
