package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Journal queries run with the workspace bound. */
interface ReviewStepRepository extends Repository<ReviewStep, UUID> {
    interface OpenJob {
        UUID getId();

        UUID getReviewId();

        UUID getEvidenceCopyId();
    }

    @NativeQuery("""
        SELECT j.id AS "id", j.review_id AS "reviewId", j.evidence_copy_id AS "evidenceCopyId"
        FROM review_job j
        JOIN person_evidence_copy c ON c.id=j.evidence_copy_id AND c.workspace_id=j.workspace_id AND c.job_id=j.id
        WHERE j.workspace_id=:workspaceId AND j.run_id=:runId AND j.attempt=:attempt AND j.status='RUNNING'
          AND j.admission_digest IS NULL AND c.state='READY'
          AND coalesce(CAST(c.payload->'copy'->>'expiresAt' AS timestamptz) > clock_timestamp(), true)
        """)
    Optional<OpenJob> findOpenJob(
            @Param("workspaceId") long workspaceId, @Param("runId") UUID runId, @Param("attempt") int attempt);

    record Claim(UUID jobId, UUID runId, int epoch) {
        public int attempt() {
            return ReviewRunKind.attempt(epoch);
        }
    }

    /** Serializes new calls while allowing independent model reservations. */
    @NativeQuery("""
        SELECT 1 FROM pg_advisory_xact_lock(hashtextextended('review-journal:' || CAST(:jobId AS text), :workspaceId))
        """)
    int lockJournal(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId);

    interface CallRow {
        UUID getId();

        @Nullable
        UUID getParentId();

        @Nullable
        Long getPracticeId();

        String getKind();

        @Nullable
        String getModel();

        UUID getRunId();

        int getLeaseEpoch();

        String getStatus();

        @Nullable
        String getContent();
    }

    String CURRENT = """
        workspace_id=:workspaceId AND job_id=:#{#claim.jobId()} AND run_id=:#{#claim.runId()}
          AND lease_epoch=:#{#claim.epoch()}
        """;

    String WRITING_ROW = """
        SELECT id AS "id", parent_id AS "parentId", practice_id AS "practiceId", kind AS "kind", model AS "model",
               run_id AS "runId", lease_epoch AS "leaseEpoch", status AS "status", CAST(content AS text) AS "content"
        FROM review_step WHERE workspace_id=:workspaceId AND job_id=:jobId AND evidence_copy_id=:copyId
        """;

    @NativeQuery(WRITING_ROW + " AND call_key=:key FOR UPDATE")
    Optional<CallRow> lockByKey(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("copyId") UUID copyId,
            @Param("key") String key);

    @NativeQuery(WRITING_ROW + " AND id=:id AND run_id=:runId AND lease_epoch=:epoch FOR UPDATE")
    Optional<CallRow> lockById(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("copyId") UUID copyId,
            @Param("id") UUID id,
            @Param("runId") UUID runId,
            @Param("epoch") int epoch);

    interface Parent {
        @Nullable
        Long getPracticeId();
    }

    @NativeQuery("SELECT practice_id AS \"practiceId\" FROM review_step WHERE " + CURRENT + """
        AND id=:id AND evidence_copy_id=:copyId AND kind='WORKFLOW' AND (status='RUNNING' OR content->>'rechecking'='true') AND content IS NOT NULL
        """)
    Optional<Parent> parent(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("copyId") UUID copyId,
            @Param("id") UUID id);

    @NativeQuery("""
        SELECT s.id FROM review_step s
        JOIN review_job j ON j.id=s.job_id AND j.workspace_id=s.workspace_id AND j.evidence_copy_id=s.evidence_copy_id
        WHERE s.workspace_id=:workspaceId AND s.job_id=:#{#claim.jobId()} AND s.id=:stepId
          AND s.run_id=:#{#claim.runId()} AND s.lease_epoch=:#{#claim.epoch()} AND s.job_attempt=:#{#claim.attempt()}
          AND (s.status='RUNNING' OR s.content->>'rechecking'='true') AND s.kind='AGENT' AND s.content IS NOT NULL AND s.practice_id=:practiceId
          AND j.admission_digest IS NULL
        FOR SHARE OF s
        """)
    Optional<UUID> lockAgentStep(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("stepId") UUID stepId,
            @Param("practiceId") long practiceId);

    @NativeQuery("""
        SELECT count(*) FROM review_step WHERE workspace_id=:workspaceId AND job_id=:jobId
        """)
    long countCalls(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId);

    @NativeQuery("""
        SELECT coalesce(sum(content_bytes),0) FROM review_step
        WHERE workspace_id=:workspaceId AND job_id=:jobId AND content IS NOT NULL AND id<>:id
        """)
    long storedBytes(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId, @Param("id") UUID id);

    @NativeQuery("SELECT count(*) FROM review_step WHERE " + CURRENT + " AND kind='AGENT' AND status='RUNNING'")
    long runningAgents(@Param("workspaceId") long workspaceId, @Param("claim") Claim claim);

    @NativeQuery("""
        SELECT EXISTS (
            SELECT 1 FROM review_step s
            JOIN review_job j ON j.workspace_id=s.workspace_id AND j.id=s.job_id AND j.evidence_copy_id=s.evidence_copy_id
            JOIN person_evidence_copy c ON c.workspace_id=s.workspace_id AND c.job_id=s.job_id AND c.id=s.evidence_copy_id
            WHERE s.workspace_id=:workspaceId AND s.job_id=:jobId AND s.evidence_copy_id=:copyId
              AND c.state='READY' AND s.kind='AGENT' AND s.status='SUCCEEDED' AND jsonb_exists(s.content,'answer')
        )
        """)
    boolean hasKeptAnswer(
            @Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId, @Param("copyId") UUID copyId);

    @Modifying
    @NativeQuery("""
        INSERT INTO review_step (id,workspace_id,job_id,call_key,parent_id,kind,practice_id,model,evidence_copy_id,
                                 job_attempt,run_id,lease_epoch,status,started_at,content,content_bytes)
        VALUES (:id,:workspaceId,:#{#claim.jobId()},:key,:parent,:kind,:practice,:model,:copyId,
                :#{#claim.attempt()},:#{#claim.runId()},:#{#claim.epoch()},'RUNNING',clock_timestamp(),
                CAST(:content AS jsonb),octet_length(:content))
        ON CONFLICT (job_id,workspace_id,evidence_copy_id,call_key) DO UPDATE SET
          job_attempt=excluded.job_attempt, run_id=excluded.run_id, lease_epoch=excluded.lease_epoch,
          status=excluded.status, reason=NULL, started_at=excluded.started_at, ended_at=NULL,
          content=excluded.content, content_bytes=excluded.content_bytes
        """)
    int start(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("copyId") UUID copyId,
            @Param("id") UUID id,
            @Param("key") String key,
            @Param("parent") @Nullable UUID parent,
            @Param("kind") String kind,
            @Param("practice") @Nullable Long practice,
            @Param("model") @Nullable String model,
            @Param("content") String content);

    @Modifying
    @NativeQuery("""
        UPDATE review_step SET job_attempt=:#{#claim.attempt()}, run_id=:#{#claim.runId()}, lease_epoch=:#{#claim.epoch()},
            content=content || jsonb_build_object('rechecking',true)
        WHERE workspace_id=:workspaceId AND id=:id AND job_id=:#{#claim.jobId()}
        """)
    int claimReuse(@Param("workspaceId") long workspaceId, @Param("claim") Claim claim, @Param("id") UUID id);

    @Modifying
    @NativeQuery("""
        UPDATE review_step SET status=:state, reason=:reason, ended_at=clock_timestamp(),
            content=CAST(:content AS jsonb), content_bytes=octet_length(:content)
        WHERE workspace_id=:workspaceId AND id=:id
        """)
    int end(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("state") String state,
            @Param("reason") @Nullable String reason,
            @Param("content") String content);

    @Modifying
    @NativeQuery("""
        UPDATE review_step SET content=CAST(:content AS jsonb), content_bytes=octet_length(:content)
        WHERE workspace_id=:workspaceId AND id=:id
        """)
    int log(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("content") String content);

    interface Row {
        UUID getId();

        UUID getJobId();

        @Nullable
        UUID getParentId();

        @Nullable
        Long getPracticeVersionId();

        String getKind();

        @Nullable
        String getModel();

        String getStatus();

        @Nullable
        String getReason();

        Instant getStartedAt();

        @Nullable
        Instant getEndedAt();

        @Nullable
        String getContent();

        long getInputTokens();

        long getOutputTokens();
    }

    @NativeQuery("""
        SELECT s.id AS "id", s.job_id AS "jobId", s.parent_id AS "parentId", s.kind AS "kind",
               p.practice_version_id AS "practiceVersionId", s.model AS "model", s.reason AS "reason",
               s.started_at AS "startedAt", s.ended_at AS "endedAt",
               CASE WHEN s.status='RUNNING' AND
                         (j.status<>'RUNNING' OR j.run_id<>s.run_id OR j.attempt<>s.job_attempt
                           OR j.evidence_copy_id IS DISTINCT FROM s.evidence_copy_id OR j.admission_digest IS NOT NULL) THEN 'STOPPED' ELSE s.status END AS "status",
               CASE WHEN :id IS NOT NULL THEN CAST(s.content AS text)
                    WHEN s.content IS NOT NULL THEN CAST(jsonb_build_object('label',s.content->'label',
                          'phase',s.content->'phase') AS text) END AS "content",
               coalesce(usage.input_tokens,0) AS "inputTokens", coalesce(usage.output_tokens,0) AS "outputTokens"
        FROM review_step s
        JOIN review_job j ON j.id=s.job_id AND j.workspace_id=s.workspace_id
        LEFT JOIN review_practice p ON p.workspace_id=j.workspace_id AND p.review_id=j.review_id
                                     AND p.practice_id=s.practice_id
        LEFT JOIN LATERAL (
            SELECT sum(e.input_tokens) AS input_tokens, sum(e.output_tokens) AS output_tokens
            FROM llm_usage_event e WHERE e.workspace_id=s.workspace_id AND e.source_id=s.job_id
              AND e.source_type='REVIEW_JOB' AND e.review_step_id=s.id
        ) usage ON true
        WHERE s.workspace_id=:workspaceId AND j.review_id=:reviewId AND (CAST(:id AS uuid) IS NULL OR s.id=:id)
        ORDER BY s.started_at,s.id
        """)
    List<Row> findSteps(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("id") @Nullable UUID id);

    @NativeQuery("""
        SELECT CAST(j.capture->'workflowMeta' AS text) FROM review_job j
        WHERE j.workspace_id=:workspaceId AND j.review_id=:reviewId
          AND jsonb_typeof(j.capture->'workflowMeta')='object'
        ORDER BY j.submitted_at,j.id
        """)
    List<String> findWorkflowMetadata(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    @NativeQuery("""
        SELECT practice_version_id FROM review_practice
        WHERE workspace_id=:workspaceId AND review_id=:reviewId AND practice_version_id IS NOT NULL
        """)
    Set<Long> findPracticeVersions(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);
}
