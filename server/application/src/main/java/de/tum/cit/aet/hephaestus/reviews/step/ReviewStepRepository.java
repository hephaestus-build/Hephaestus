package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import java.math.BigDecimal;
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

        @Nullable
        String getMeta();
    }

    @NativeQuery("""
        SELECT j.id AS "id", j.review_id AS "reviewId", j.evidence_copy_id AS "evidenceCopyId",
               CAST(j.capture->'workflowMeta' AS text) AS "meta"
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

        String getInput();

        String getKind();

        @Nullable
        String getEffort();

        @Nullable
        String getModel();

        UUID getRunId();

        int getLeaseEpoch();

        String getStatus();

        @Nullable
        Instant getStartedAt();

        @Nullable
        String getContent();
    }

    String CURRENT = """
        workspace_id=:workspaceId AND job_id=:#{#claim.jobId()} AND run_id=:#{#claim.runId()}
          AND lease_epoch=:#{#claim.epoch()}
        """;

    String WRITING_ROW = """
        SELECT id AS "id", input_digest AS "input", kind, parent_id AS "parentId", practice_id AS "practiceId", effort AS "effort", model AS "model",
               run_id AS "runId", lease_epoch AS "leaseEpoch", status AS "status", started_at AS "startedAt", CAST(content AS text) AS "content"
        FROM review_step WHERE workspace_id=:workspaceId AND job_id=:jobId AND evidence_copy_id=:copyId AND reader_id IS NULL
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
        AND id=:id AND evidence_copy_id=:copyId AND kind='WORKFLOW' AND status='RUNNING' AND content IS NOT NULL AND reader_id IS NULL
        """)
    Optional<Parent> parent(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("copyId") UUID copyId,
            @Param("id") UUID id);

    @NativeQuery("""
        SELECT s.id FROM review_step s
        JOIN review_job j ON j.id=s.job_id AND j.workspace_id=s.workspace_id AND j.evidence_copy_id=s.evidence_copy_id
        WHERE s.workspace_id=:workspaceId AND s.job_id=:#{#claim.jobId()} AND s.id=:stepId AND s.reader_id IS NULL
          AND s.run_id=:#{#claim.runId()} AND s.lease_epoch=:#{#claim.epoch()} AND s.job_attempt=:#{#claim.attempt()}
          AND s.status='RUNNING' AND s.started_at IS NOT NULL AND s.kind='AGENT' AND s.content IS NOT NULL AND s.practice_id=:practiceId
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
            AND practice_id=:practiceId AND kind='AGENT' AND reader_id IS NULL
        """)
    long countAgents(
            @Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId, @Param("practiceId") long practiceId);

    @NativeQuery("""
        SELECT EXISTS (
            SELECT 1 FROM review_step s
            JOIN review_job j ON j.workspace_id=s.workspace_id AND j.id=s.job_id AND j.evidence_copy_id=s.evidence_copy_id
            JOIN person_evidence_copy c ON c.workspace_id=s.workspace_id AND c.job_id=s.job_id AND c.id=s.evidence_copy_id
            WHERE s.workspace_id=:workspaceId AND s.job_id=:jobId AND s.evidence_copy_id=:copyId
              AND c.state='READY' AND s.reader_id IS NULL AND s.kind='AGENT' AND s.status='SUCCEEDED' AND jsonb_exists(s.content,'answer')
        )
        """)
    boolean hasKeptAnswer(
            @Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId, @Param("copyId") UUID copyId);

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
        INSERT INTO review_step (id,workspace_id,job_id,call_key,input_digest,kind,parent_id,practice_id,phase,branch,model,effort,
                                 evidence_copy_id,job_attempt,run_id,lease_epoch,status,asked_at,content,content_bytes)
        VALUES (:id,:workspaceId,:#{#claim.jobId()},:#{#call.key()},:#{#call.input()},:#{#call.kind().name()},:#{#call.parent()},:practice,
                :#{#call.phase()},:#{#call.branch()},:#{#call.model()?.name()},:#{#call.effort()?.name()},:copyId,
                :#{#claim.attempt()},:#{#claim.runId()},:#{#claim.epoch()},'RUNNING',clock_timestamp(),
                CAST(:content AS jsonb),octet_length(:content))
        ON CONFLICT (job_id,workspace_id,evidence_copy_id,call_key) DO UPDATE SET
          job_attempt=excluded.job_attempt, run_id=excluded.run_id, lease_epoch=excluded.lease_epoch,
          parent_id=excluded.parent_id, phase=excluded.phase, branch=excluded.branch,
          status=excluded.status, reason=NULL, asked_at=excluded.asked_at, started_at=NULL, ended_at=NULL,
          content=excluded.content, content_bytes=excluded.content_bytes
        WHERE review_step.reader_id IS NULL
        """)
    int ask(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("copyId") UUID copyId,
            @Param("id") UUID id,
            @Param("call") ReviewSteps.Begin call,
            @Param("practice") @Nullable Long practice,
            @Param("content") String content);

    @Modifying
    @NativeQuery("""
        UPDATE review_step SET job_attempt=:#{#claim.attempt()}, started_at=clock_timestamp(), ended_at=NULL,
               status='RUNNING', reason=NULL, content=CAST(:content AS jsonb), content_bytes=octet_length(:content)
        WHERE workspace_id=:workspaceId AND id=:id AND job_id=:#{#claim.jobId()}
        """)
    int started(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("id") UUID id,
            @Param("content") String content);

    @Modifying
    @NativeQuery("""
        UPDATE review_step SET run_id=:#{#claim.runId()}, lease_epoch=:#{#claim.epoch()},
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

        String getKey();

        String getInput();

        String getKind();

        int getAttempt();

        @Nullable
        UUID getParentId();

        @Nullable
        Long getPracticeVersionId();

        @Nullable
        String getPhase();

        @Nullable
        String getBranch();

        @Nullable
        String getModel();

        @Nullable
        String getModelName();

        @Nullable
        String getEffort();

        String getStatus();

        @Nullable
        String getReason();

        Instant getAskedAt();

        @Nullable
        Instant getStartedAt();

        @Nullable
        Instant getEndedAt();

        @Nullable
        String getContent();

        int getRefusedAnswers();

        long getModelCalls();

        long getInputTokens();

        long getCachedTokens();

        long getOutputTokens();

        @Nullable
        BigDecimal getCostUsd();

        boolean getPriced();

        boolean getIncludesUpperBound();
    }

    @NativeQuery("""
        SELECT s.id AS "id", s.job_id AS "jobId", s.call_key AS "key", s.input_digest AS "input", s.kind, s.job_attempt AS "attempt",
               parent.id AS "parentId", p.practice_version_id AS "practiceVersionId", s.phase, s.branch, s.model,
               usage.model_name AS "modelName", s.effort, s.reason, s.asked_at AS "askedAt",
               s.started_at AS "startedAt", s.ended_at AS "endedAt", s.status,
               CASE WHEN CAST(:id AS uuid) IS NOT NULL THEN CAST(s.content AS text)
                    WHEN s.content IS NOT NULL THEN CAST(jsonb_build_object('label',s.content->'label') AS text)
                    END AS "content",
               coalesce(CAST(s.content->>'refusedAnswers' AS integer),0) AS "refusedAnswers",
               coalesce(usage.model_calls,0) AS "modelCalls", coalesce(usage.input_tokens,0) AS "inputTokens",
               coalesce(usage.cached_tokens,0) AS "cachedTokens", coalesce(usage.output_tokens,0) AS "outputTokens",
               usage.cost_usd AS "costUsd", coalesce(usage.priced,false) AS "priced",
               coalesce(usage.has_bound,false) AS "includesUpperBound"
        FROM review_step s
        JOIN review_job j ON j.id=s.job_id AND j.workspace_id=s.workspace_id
        LEFT JOIN review_step parent ON parent.id=s.parent_id AND parent.workspace_id=s.workspace_id
                                     AND parent.job_id=s.job_id AND parent.evidence_copy_id=s.evidence_copy_id
                                     AND parent.reader_id IS NULL
        LEFT JOIN review_practice p ON p.workspace_id=j.workspace_id AND p.review_id=j.review_id
                                     AND p.practice_id=s.practice_id
        LEFT JOIN LATERAL (
            SELECT CASE WHEN count(DISTINCT e.model)=1 THEN min(e.model) END AS model_name,
                   sum(e.total_calls) AS model_calls, sum(e.input_tokens) AS input_tokens,
                   sum(e.cache_read_tokens+e.cache_write_tokens) AS cached_tokens, sum(e.output_tokens) AS output_tokens,
                   sum(CASE WHEN e.call_state='OPEN' OR e.pricing_state='UNPRICED'
                            THEN e.cost_bound_usd ELSE e.cost_usd END) AS cost_usd,
                   bool_and(e.cost_bound_usd IS NOT NULL OR e.pricing_state<>'UNPRICED') AS priced,
                   bool_or(e.cost_bound_usd IS NOT NULL AND (e.call_state='OPEN' OR e.pricing_state='UNPRICED')) AS has_bound
            FROM llm_usage_event e WHERE e.workspace_id=s.workspace_id AND e.source_id=s.job_id
              AND e.source_type='REVIEW_JOB' AND e.review_step_id=s.id AND s.content IS NOT NULL
        ) usage ON true
        WHERE s.workspace_id=:workspaceId AND j.review_id=:reviewId AND s.reader_id IS NULL
          AND (CAST(:id AS uuid) IS NULL OR s.id=:id)
        ORDER BY s.asked_at,s.id
        """)
    List<Row> findSteps(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("id") @Nullable UUID id);

    @NativeQuery("""
        SELECT s.id FROM review_step s
        JOIN review_step current_call ON current_call.workspace_id=s.workspace_id
          AND current_call.job_id=s.job_id AND current_call.evidence_copy_id=s.evidence_copy_id
        WHERE s.workspace_id=:workspaceId AND current_call.id=:id AND s.id IN (:origins)
          AND s.reader_id IS NULL AND s.content IS NOT NULL
        """)
    Set<UUID> visibleOrigins(
            @Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("origins") Set<UUID> origins);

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
