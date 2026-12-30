package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Journal queries run with the workspace bound. */
interface ReviewStepRepository extends Repository<ReviewStep, UUID> {
    @NativeQuery("SELECT public.clear_earlier_result_calls(:workspaceId, CAST(:results AS uuid[]))")
    long clearEarlierResults(long workspaceId, UUID[] results);

    // A workflow can supply the call of a quote. Bind it to the result's review and captured copy before using it.
    // The index counts the quotes of one problem, or the result's own quotes, in their order.
    @NativeQuery("""
        SELECT s.id AS "callId", refs.problem_id AS "problemId", refs.n AS "citationIndex", refs.example
        FROM (
            SELECT r.workspace_id,r.id,r.review_id,r.evidence_copy_id
            FROM result r WHERE r.workspace_id=:workspaceId AND r.id=:resultId AND\s""" + BoardAudience.STAFF_RESULT + """
        ) r
        JOIN LATERAL (
            SELECT e.problem_id, e.call, e.use='EXAMPLE' AS example,
              CAST(row_number() OVER (PARTITION BY e.problem_id, e.use ORDER BY e.ordinal) - 1 AS integer) AS n
            FROM evidence e
            WHERE e.workspace_id=r.workspace_id AND e.result_id=r.id AND e.use IN ('CLAIM','EXAMPLE')
        ) refs ON true
        JOIN review_job j ON j.workspace_id=r.workspace_id AND j.review_id=r.review_id
        JOIN review_step s ON s.workspace_id=j.workspace_id AND s.job_id=j.id AND s.evidence_copy_id=r.evidence_copy_id
          AND CAST(s.id AS text)=refs.call
        WHERE s.status='SUCCEEDED' AND s.content IS NOT NULL
        ORDER BY refs.problem_id,refs.example,refs.n
        """)
    List<ReviewStepQuery.CitationCall> citationCalls(long workspaceId, UUID resultId);

    interface PrivateFeedbackPlan {
        UUID getId();

        UUID getJobId();

        String getBinding();
    }

    @NativeQuery("""
        SELECT s.id, s.job_id AS "jobId", CAST(s.content->'feedbackReader' AS text) AS binding
        FROM review_step s
        WHERE s.workspace_id=:workspaceId AND s.id IN (:ids) AND s.reader_id=:accountId
          AND jsonb_typeof(s.content->'feedbackReader')='object'
        """)
    List<PrivateFeedbackPlan> privateFeedbackPlans(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("ids") Collection<UUID> ids);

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

        boolean getFeedbackCall();

        boolean getPrivateCall();

        boolean getHasContent();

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
               CASE WHEN s.reader_key IS NULL THEN s.parent_id END AS "parentId",
               CASE WHEN s.reader_id IS NULL THEN s.phase END AS phase, s.model,
               CAST(CASE WHEN s.reader_key IS NOT NULL THEN NULL
                         WHEN s.kind='WORKFLOW' THEN s.content->'asked'->'practices'
                         ELSE parent.content->'asked'->'practices' END AS text) AS "practices",
               usage.model_name AS "modelName", s.effort, s.reason, s.asked_at AS "askedAt",
               s.started_at AS "startedAt", s.ended_at AS "endedAt", s.status,
               s.reader_key IS NOT NULL AS "feedbackCall", s.reader_id IS NOT NULL AS "privateCall",
               s.content IS NOT NULL AS "hasContent",
               CASE WHEN s.reader_id IS NULL OR s.reader_id=CAST(:reader AS bigint) THEN
                    CASE WHEN CAST(:id AS uuid) IS NOT NULL THEN CAST(s.content AS text)
                         WHEN s.content IS NOT NULL THEN CAST(jsonb_build_object('label',s.content->'label') AS text)
                    END END AS "content",
               CASE WHEN s.reader_id IS NULL OR s.reader_id=CAST(:reader AS bigint)
                    THEN coalesce(CAST(s.content->>'refusedAnswers' AS integer),0)
                    ELSE 0 END AS "refusedAnswers",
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
              AND e.source_type='REVIEW_JOB' AND (s.content IS NOT NULL OR s.reader_key IS NOT NULL)
              AND e.review_step_id IN (
                  SELECT s.id WHERE s.kind='AGENT'
                  UNION ALL
                  SELECT child.id FROM review_step child
                  WHERE s.kind='WORKFLOW' AND child.kind='AGENT' AND child.reader_key IS NULL AND child.parent_id=s.id
                    AND child.workspace_id=s.workspace_id AND child.job_id=s.job_id AND child.evidence_copy_id=s.evidence_copy_id
              )
        ) usage ON true
        WHERE s.workspace_id=:workspaceId AND j.review_id=:reviewId
          AND (CAST(:id AS uuid) IS NULL OR s.id=:id)
          AND (NOT :excludeFeedback OR s.reader_key IS NULL)
          AND (CAST(:reader AS bigint) IS NULL OR s.reader_id=CAST(:reader AS bigint)
               OR (s.reader_id IS NULL AND s.reader_key=CAST(:workReader AS uuid)))
        ORDER BY s.asked_at,s.id
        """)
    List<Row> findSteps(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("id") @Nullable UUID id,
            @Param("reader") @Nullable Long reader,
            @Param("excludeFeedback") boolean excludeFeedback,
            @Param("workReader") @Nullable UUID workReader);

    @NativeQuery("""
        SELECT s.id FROM review_step s
        JOIN review_step current_call ON current_call.workspace_id=s.workspace_id
          AND current_call.job_id=s.job_id AND current_call.evidence_copy_id=s.evidence_copy_id
        WHERE s.workspace_id=:workspaceId AND current_call.id=:id AND s.id IN (:origins)
          AND s.content IS NOT NULL
          AND (s.reader_id IS NULL OR s.reader_id=current_call.reader_id)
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
