package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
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
    // A workflow can supply the call field. Bind it to the result's review and captured copy before using it.
    @NativeQuery("""
        SELECT s.id AS "callId", refs.problem_id AS "problemId", CAST(c.n - 1 AS integer) AS "citationIndex", refs.example
        FROM (
            SELECT r.workspace_id,r.id,r.review_id,r.evidence_copy_id,r.evidence,r.example
            FROM result r WHERE r.workspace_id=:workspaceId AND r.id=:resultId AND\s""" + BoardAudience.STAFF_RESULT + """
        ) r
        CROSS JOIN LATERAL (
            SELECT p.id AS problem_id,p.citations,false AS example FROM problem p
            WHERE p.workspace_id=r.workspace_id AND p.result_id=r.id
            UNION ALL SELECT NULL,r.evidence->'citations',false
            UNION ALL SELECT NULL,jsonb_build_array(r.example->'citation'),true
        ) refs
        CROSS JOIN LATERAL jsonb_array_elements(refs.citations) WITH ORDINALITY c(citation,n)
        JOIN review_job j ON j.workspace_id=r.workspace_id AND j.review_id=r.review_id
        JOIN review_step s ON s.workspace_id=j.workspace_id AND s.job_id=j.id AND s.evidence_copy_id=r.evidence_copy_id
          AND CAST(s.id AS text)=c.citation->>'call'
        WHERE s.status='SUCCEEDED' AND s.content IS NOT NULL
        ORDER BY refs.problem_id,refs.example,c.n
        """)
    List<ReviewStepQuery.CitationCall> citationCalls(long workspaceId, UUID resultId);

    @NativeQuery("""
        WITH ranked AS (
            SELECT i.practice_id, s.id, count(*) AS items,
                   count(*) OVER (PARTITION BY i.practice_id) AS total,
                   row_number() OVER (PARTITION BY i.practice_id ORDER BY s.ended_at DESC, s.id) AS position
            FROM review_item i JOIN review_step s ON s.workspace_id=i.workspace_id AND s.id=i.failed_step_id
            WHERE i.workspace_id=:workspaceId AND i.review_id=:reviewId AND s.status='FAILED'
            GROUP BY i.practice_id, s.id
        )
        SELECT r.practice_id AS "practiceId", r.items, r.total, s.id, s.job_id AS "jobId", s.reason,
               s.content IS NOT NULL AS kept, s.content->'failure'->>'message' AS message,
               s.content->'failure'->>'at' AS place
        FROM ranked r JOIN review_step s ON s.workspace_id=:workspaceId AND s.id=r.id
        WHERE r.position<=20 ORDER BY r.practice_id, r.position
        """)
    List<ReviewStepQuery.Failure> failures(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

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
        SELECT 1 FROM pg_advisory_xact_lock(hashtextextended('review-journal:' || CAST(:reviewId AS text), :workspaceId))
        """)
    int lockJournal(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    interface CallRow {
        UUID getId();

        String getKind();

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
        SELECT id AS "id", kind,
               run_id AS "runId", lease_epoch AS "leaseEpoch", status AS "status", started_at AS "startedAt", CAST(content AS text) AS "content"
        FROM review_step WHERE workspace_id=:workspaceId AND job_id=:jobId AND evidence_copy_id=:copyId
        """;

    @NativeQuery(WRITING_ROW + " AND call_key=:key FOR UPDATE")
    Optional<CallRow> lockByKey(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("copyId") UUID copyId,
            @Param("key") String key);

    @NativeQuery("""
        SELECT EXISTS(SELECT 1 FROM review_item WHERE workspace_id=:workspaceId AND failed_step_id=:id)
        """)
    boolean explainsItem(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    @NativeQuery(WRITING_ROW + " AND id=:id AND run_id=:runId AND lease_epoch=:epoch FOR UPDATE")
    Optional<CallRow> lockById(
            @Param("workspaceId") long workspaceId,
            @Param("jobId") UUID jobId,
            @Param("copyId") UUID copyId,
            @Param("id") UUID id,
            @Param("runId") UUID runId,
            @Param("epoch") int epoch);

    @NativeQuery("SELECT id FROM review_step WHERE " + CURRENT + """
        AND id=:id AND evidence_copy_id=:copyId AND kind='WORKFLOW' AND status='RUNNING' AND content IS NOT NULL
        """)
    Optional<UUID> parent(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("copyId") UUID copyId,
            @Param("id") UUID id);

    interface AgentCall {
        UUID getId();

        @Nullable
        String getPractice();
    }

    @NativeQuery("""
        SELECT s.id, CASE WHEN jsonb_array_length(parent.content->'asked'->'practices')=1
                          THEN parent.content->'asked'->'practices'->>0 END AS "practice"
        FROM review_step s
        JOIN review_job j ON j.id=s.job_id AND j.workspace_id=s.workspace_id AND j.evidence_copy_id=s.evidence_copy_id
        LEFT JOIN review_step parent ON parent.id=s.parent_id AND parent.workspace_id=s.workspace_id
                                     AND parent.job_id=s.job_id AND parent.evidence_copy_id=s.evidence_copy_id
        WHERE s.workspace_id=:workspaceId AND s.job_id=:#{#claim.jobId()} AND s.id=:stepId
          AND s.run_id=:#{#claim.runId()} AND s.lease_epoch=:#{#claim.epoch()} AND s.job_attempt=:#{#claim.attempt()}
          AND s.status='RUNNING' AND s.started_at IS NOT NULL AND s.kind='AGENT' AND s.content IS NOT NULL
          AND j.admission_digest IS NULL
        FOR SHARE OF s
        """)
    Optional<AgentCall> lockAgentStep(
            @Param("workspaceId") long workspaceId, @Param("claim") Claim claim, @Param("stepId") UUID stepId);

    @NativeQuery("""
        SELECT count(*) FROM review_step s
        JOIN review_job j ON j.workspace_id=s.workspace_id AND j.id=s.job_id
        WHERE s.workspace_id=:workspaceId AND j.review_id=:reviewId
        """)
    long countCalls(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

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
        INSERT INTO review_step (id,workspace_id,job_id,call_key,kind,parent_id,phase,model,effort,
                                 evidence_copy_id,job_attempt,run_id,lease_epoch,status,asked_at,content,content_bytes)
        VALUES (:id,:workspaceId,:#{#claim.jobId()},:key,:#{#call.kind().name()},:#{#call.parent()},
                :#{#call.phase()},:#{#call.model()?.name()},:#{#call.effort()?.name()},:copyId,
                :#{#claim.attempt()},:#{#claim.runId()},:#{#claim.epoch()},'RUNNING',clock_timestamp(),
                CAST(:content AS jsonb),octet_length(:content))
        ON CONFLICT (job_id,workspace_id,evidence_copy_id,call_key) DO UPDATE SET
          job_attempt=excluded.job_attempt, run_id=excluded.run_id, lease_epoch=excluded.lease_epoch,
          parent_id=excluded.parent_id, phase=excluded.phase, model=excluded.model, effort=excluded.effort, kind=excluded.kind,
          status=excluded.status, reason=NULL, asked_at=excluded.asked_at, started_at=NULL, ended_at=NULL,
          content=excluded.content, content_bytes=excluded.content_bytes
        """)
    int ask(
            @Param("workspaceId") long workspaceId,
            @Param("claim") Claim claim,
            @Param("copyId") UUID copyId,
            @Param("id") UUID id,
            @Param("key") String key,
            @Param("call") ReviewSteps.Begin call,
            @Param("content") String content);

    @Modifying
    @NativeQuery("""
        UPDATE review_step SET started_at=clock_timestamp()
        WHERE
        """ + CURRENT + " AND id=:id")
    int started(@Param("workspaceId") long workspaceId, @Param("claim") Claim claim, @Param("id") UUID id);

    @NativeQuery("""
        SELECT (content - ARRAY['asked','label','log','places']) = (CAST(:content AS jsonb) - 'places')
        FROM review_step WHERE workspace_id=:workspaceId AND id=:id
        """)
    boolean sameEnd(@Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("content") String content);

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

        String getKind();

        int getAttempt();

        @Nullable
        UUID getParentId();

        @Nullable
        String getPractices();

        @Nullable
        String getPhase();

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
        SELECT s.id AS "id", s.job_id AS "jobId", s.call_key AS "key", s.kind, s.job_attempt AS "attempt",
               s.parent_id AS "parentId", s.phase, s.model,
               CAST(CASE WHEN s.kind='WORKFLOW' THEN s.content->'asked'->'practices'
                         ELSE parent.content->'asked'->'practices' END AS text) AS "practices",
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
        LEFT JOIN LATERAL (
            SELECT CASE WHEN count(DISTINCT e.model)=1 THEN min(e.model) END AS model_name,
                   sum(e.total_calls) AS model_calls, sum(e.input_tokens) AS input_tokens,
                   sum(e.cache_read_tokens+e.cache_write_tokens) AS cached_tokens, sum(e.output_tokens) AS output_tokens,
                   sum(CASE WHEN e.call_state='OPEN' OR e.pricing_state='UNPRICED'
                            THEN e.cost_bound_usd ELSE e.cost_usd END) AS cost_usd,
                   bool_and(e.cost_bound_usd IS NOT NULL OR e.pricing_state<>'UNPRICED') AS priced,
                   bool_or(e.cost_bound_usd IS NOT NULL AND (e.call_state='OPEN' OR e.pricing_state='UNPRICED')) AS has_bound
            FROM llm_usage_event e WHERE e.workspace_id=s.workspace_id AND e.source_id=s.job_id
              AND e.source_type='REVIEW_JOB' AND s.content IS NOT NULL
              AND e.review_step_id IN (
                  SELECT s.id WHERE s.kind='AGENT'
                  UNION ALL
                  SELECT child.id FROM review_step child
                  WHERE s.kind='WORKFLOW' AND child.kind='AGENT' AND child.parent_id=s.id
                    AND child.workspace_id=s.workspace_id AND child.job_id=s.job_id AND child.evidence_copy_id=s.evidence_copy_id
              )
        ) usage ON true
        WHERE s.workspace_id=:workspaceId AND j.review_id=:reviewId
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
          AND s.content IS NOT NULL
        """)
    Set<UUID> visibleOrigins(
            @Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("origins") Set<UUID> origins);

    interface WorkflowMetadata {
        String getMetadata();

        @Nullable
        String getPractices();
    }

    @NativeQuery("""
        SELECT CAST(j.capture->'workflowMeta' AS text) AS "metadata",
               CAST(j.capture->'workflowPractices' AS text) AS "practices"
        FROM review_job j
        WHERE j.workspace_id=:workspaceId AND j.review_id=:reviewId
          AND jsonb_typeof(j.capture->'workflowMeta')='object'
        ORDER BY j.submitted_at,j.id
        """)
    List<WorkflowMetadata> findWorkflowMetadata(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    @NativeQuery("""
        SELECT practice_version_id FROM review_practice
        WHERE workspace_id=:workspaceId AND review_id=:reviewId AND practice_version_id IS NOT NULL
        """)
    Set<Long> findPracticeVersions(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);
}
