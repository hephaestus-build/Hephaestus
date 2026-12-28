package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewCallUsage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewSpend;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface LlmUsageEventRepository extends JpaRepository<LlmUsageEvent, UUID> {
    /**
     * The runs among the ledger rows of {@code e}: one per job attempt and one per conversation turn attempt. Every call of an
     * attempt, a practice script call included, carries the job or turn id and the attempt number, so it counts toward
     * that run and never as a run of its own.
     */
    String RUNS =
            "COUNT(DISTINCT (e.source_id, e.source_attempt)) FILTER (WHERE e.total_calls > 0 AND e.source_type <> 'PROBE')";

    /**
     * Whether ledger row {@code e} counts at its upper bound ({@code cost_bound_usd}): its call is still open, or it
     * has no price, which a call whose usage was not measured never gets. Such a row is never an exact cost.
     */
    String BOUNDED = "(e.cost_bound_usd IS NOT NULL AND (e.call_state = 'OPEN' OR e.pricing_state = 'UNPRICED'))";

    /** Whether nobody knows what ledger row {@code e} cost: it has no price and no upper bound. */
    String UNKNOWN = "(e.pricing_state = 'UNPRICED' AND e.cost_bound_usd IS NULL)";

    /**
     * What ledger row {@code e} adds to a spend total: its upper bound while it is {@link #BOUNDED}, else its measured
     * cost. {@code NULL} only for an {@link #UNKNOWN} row. The monthly totals use the same rule in the database function llm_charge.
     */
    String SPEND =
            "(CASE WHEN " + BOUNDED + " THEN e.cost_bound_usd WHEN e.pricing_state <> 'UNPRICED' THEN e.cost_usd END)";

    /**
     * The measured cost that ledger row {@code e} adds to confirmed spend: its cost once it has a price and does not
     * count at its upper bound. {@link #SPEND} is this plus the bound of each {@link #BOUNDED} row.
     */
    String CONFIRMED = "(CASE WHEN NOT " + BOUNDED + " AND e.pricing_state <> 'UNPRICED' THEN e.cost_usd END)";

    /**
     * Uses with at least one call whose cost is {@link #UNKNOWN}: one per run or manual capability test. A practice
     * script row carries the job id and attempt of its run, so it counts toward that run and never on its own.
     */
    String UNPRICED_RUNS = "COUNT(DISTINCT (e.source_id, e.source_attempt)) FILTER (WHERE " + UNKNOWN + ")";

    /**
     * Whether workspace {@code w} has an enabled own-provider model on an enabled own-provider
     * connection. No binding to that model is needed. The instance policy on own providers is not
     * part of it, because models that are already connected keep working after an instance admin
     * turns that policy off.
     */
    String OWN_PROVIDER_CONNECTED =
            "EXISTS (SELECT 1 FROM workspace_llm_model m JOIN workspace_llm_connection c ON c.id ="
                    + " m.connection_id AND c.workspace_id = m.workspace_id WHERE m.workspace_id = w.id"
                    + " AND m.enabled AND c.enabled)";

    /**
     * Keep calls without a workspace for the current UTC month. Personal calls also keep the previous month.
     * A personal retry can reuse a previous call. A person's share uses the retained calls of this month.
     */
    @WorkspaceAgnostic("Retention removes expired usage rows across all workspaces")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "DELETE FROM llm_usage_event WHERE id IN (  SELECT e.id FROM llm_usage_event e"
                    + " WHERE e.occurred_at < :cutoff AND NOT (e.workspace_id IS NULL"
                    + " AND e.occurred_at >= (date_trunc('month', timezone('UTC', now()))"
                    + " - CASE WHEN e.source_type = 'PERSONAL_CONVERSATION' THEN interval '1 month' ELSE interval '0' END)"
                    + " AT TIME ZONE 'UTC') LIMIT :batchSize)",
            nativeQuery = true)
    int deleteExpired(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    /** A personal call stays personal even when erasure clears its payer. */
    @WorkspaceAgnostic("Only instance model tests and report drafts, with no workspace or personal calls")
    @Query(
            value = "SELECT COALESCE(SUM(" + SPEND + "), 0) AS heldUsd,"
                    + " COALESCE(SUM(" + CONFIRMED + "), 0) AS confirmedUsd,"
                    + " COALESCE(SUM(e.cost_bound_usd) FILTER (WHERE e.call_state = 'OPEN'), 0) AS openUsd,"
                    + " COALESCE(SUM(e.cost_bound_usd) FILTER (WHERE " + BOUNDED + "), 0) AS upperBoundUsd,"
                    + " COUNT(*) FILTER (WHERE " + BOUNDED + ") AS unmeasuredCalls,"
                    + " COALESCE(BOOL_OR(" + UNKNOWN + "), false) AS unknown"
                    + " FROM llm_usage_event e WHERE e.funding_source = 'INSTANCE' AND e.workspace_id IS NULL"
                    + " AND e.source_type IN ('PROBE', 'PRODUCT_FEEDBACK_DRAFT')"
                    + " AND e.occurred_at >= :from AND e.occurred_at < :to",
            nativeQuery = true)
    InstallationSpend installationSpend(@Param("from") Instant from, @Param("to") Instant to);

    interface InstallationSpend {
        BigDecimal getHeldUsd();

        BigDecimal getConfirmedUsd();

        BigDecimal getOpenUsd();

        BigDecimal getUpperBoundUsd();

        long getUnmeasuredCalls();

        boolean getUnknown();
    }

    /** The shared purse is a stored total. A single payer's share uses the index on payer and month. */
    @WorkspaceAgnostic("The personal purse belongs to the installation")
    @Query(value = """
            SELECT COALESCE(b.confirmed_usd + b.upper_bound_usd, 0) AS shared,
                   COALESCE(b.unknown_calls > 0, false) AS unknown,
                   (SELECT COALESCE(SUM(""" + SPEND + """
                   ),0) FROM llm_usage_event e WHERE e.workspace_id IS NULL AND e.payer_account_id = :accountId
                       AND e.source_type = 'PERSONAL_CONVERSATION' AND e.occurred_at >= :from AND e.occurred_at < :to) AS account
            FROM (VALUES (1)) singleton(id) LEFT JOIN llm_budget b
              ON b.workspace_id IS NULL AND b.purse = 'PERSONAL'
                 AND b.month_start = (CAST(:from AS timestamptz) AT TIME ZONE 'UTC')::date
            """, nativeQuery = true)
    PersonalSpend personalSpend(
            @Param("accountId") long accountId, @Param("from") Instant from, @Param("to") Instant to);

    /**
     * This UTC month's calls of unknown cost, by source: personal calls, as {@link #personalSpend} reads them, and
     * probes. The database clock sets the month.
     */
    @WorkspaceAgnostic("Counts calls of the whole instance; the count names no workspace")
    @Query(
            value = "SELECT e.source_type AS source, count(*) AS calls FROM llm_usage_event e WHERE " + UNKNOWN
                    + " AND (e.source_type = 'PROBE' OR (e.source_type = 'PERSONAL_CONVERSATION'"
                    + " AND e.workspace_id IS NULL AND e.funding_source = 'INSTANCE'))"
                    + " AND e.occurred_at >= date_trunc('month', timezone('UTC', now())) AT TIME ZONE 'UTC'"
                    + " AND e.occurred_at < (date_trunc('month', timezone('UTC', now())) + interval '1 month')"
                    + " AT TIME ZONE 'UTC' GROUP BY e.source_type",
            nativeQuery = true)
    List<UnknownCostCalls> unknownCostCallsThisMonth();

    /** One row of {@link #unknownCostCallsThisMonth}. */
    interface UnknownCostCalls {
        String getSource();

        long getCalls();
    }

    /** One row of {@link #personalSpend}. */
    interface PersonalSpend {
        BigDecimal getShared();

        BigDecimal getAccount();

        boolean getUnknown();
    }

    @WorkspaceAgnostic("Repricing reads the frozen global catalog identity of one instance-funded call")
    @Query(
            "SELECT e.appliedInstanceModelId FROM LlmUsageEvent e WHERE e.id=:id AND e.fundingSource=de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource.INSTANCE")
    Optional<Long> findAppliedInstanceModelId(@Param("id") UUID id);

    /** The clock that owns durable call recovery deadlines. */
    @WorkspaceAgnostic("The database clock reads no workspace data")
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseClock();

    /**
     * Writes one call {@code OPEN}, dated by the database clock, which every lease compares with. Its measurement is
     * zero until the call ends; {@code costUsd} is zero for a priced or free model and {@code null} for an unpriced one.
     * The call's upper bound counts in its place ({@link #SPEND}).
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
        INSERT INTO llm_usage_event (
            id, workspace_id, run_id, lease_epoch, action_id, settle_after, initial_pricing_state, call_state, job_type, source_type, source_id, source_attempt,
            review_id, model_kind, practice_id, review_step_id, model, cost_usd, pricing_state, funding_source, applied_price_id,
            applied_workspace_model_id, applied_instance_model_id, applied_per_1m_input_usd, applied_per_1m_output_usd,
            applied_per_1m_cache_read_usd, applied_per_1m_cache_write_usd, cost_bound_usd, total_calls, started_at,
            occurred_at
        ) VALUES (
            :id, :#{#call.workspaceId()}, :#{#call.runId()}, :#{#call.leaseEpoch()}, :#{#call.actionId()}, :#{#call.settleAfter()}, :#{#call.price().pricingState().name()}, 'OPEN', :#{#call.jobType()},
            :#{#call.sourceType().name()}, :#{#call.sourceId()}, :#{#call.sourceAttempt()}, :#{#call.reviewId()},
            :#{#call.modelKind().name()}, :#{#call.session()?.practiceId()},
            :#{#call.session()?.stepId()}, :#{#call.model()}, :costUsd,
            :#{#call.price().pricingState().name()}, :#{#call.price().fundingSource().name()},
            :#{#call.price().appliedPriceId()}, :#{#call.price().appliedWorkspaceModelId()}, :#{#call.appliedInstanceModelId()},
            :#{#call.price().per1mInputUsd()}, :#{#call.price().per1mOutputUsd()},
            :#{#call.price().per1mCacheReadUsd()}, :#{#call.price().per1mCacheWriteUsd()}, :#{#call.costBoundUsd()},
            1, COALESCE(:at, clock_timestamp()), COALESCE(:at, clock_timestamp())
        )
        """, nativeQuery = true)
    int insertOpen(
            @Param("id") UUID id,
            @Param("call") LlmUsageRecorder.OpenCall call,
            @Param("at") @Nullable Instant at,
            @Param("costUsd") @Nullable BigDecimal costUsd);

    /**
     * Writes one personal call {@code OPEN}, dated {@code at}: the grant's own clock, sampled after its locks, so the row
     * falls in the month whose caps the grant checked. The personal purse pays, and the account is its payer.
     */
    @WorkspaceAgnostic("A personal call has no workspace; the personal purse of the instance pays it")
    @Modifying(flushAutomatically = true)
    @Query(value = """
        INSERT INTO llm_usage_event (
            id, workspace_id, lease_epoch, settle_after, initial_pricing_state, call_state, job_type, source_type,
            source_id, source_attempt, model_kind, model, cost_usd, pricing_state, funding_source, applied_price_id,
            applied_instance_model_id, applied_per_1m_input_usd, applied_per_1m_output_usd, applied_per_1m_cache_read_usd,
            applied_per_1m_cache_write_usd, cost_bound_usd, total_calls, payer_account_id, started_at, occurred_at
        ) VALUES (
            :#{#call.id()}, NULL, :#{#call.leaseEpoch()}, :#{#call.settleAfter()}, :#{#call.price().pricingState().name()},
            'OPEN', 'PERSONAL_CONVERSATION', 'PERSONAL_CONVERSATION', :#{#call.attemptId()}, :#{#call.leaseEpoch()},
            'CHAT', :#{#call.model()}, :costUsd, :#{#call.price().pricingState().name()}, 'INSTANCE',
            :#{#call.price().appliedPriceId()}, :#{#call.modelId()}, :#{#call.price().per1mInputUsd()},
            :#{#call.price().per1mOutputUsd()}, :#{#call.price().per1mCacheReadUsd()},
            :#{#call.price().per1mCacheWriteUsd()}, :#{#call.costBoundUsd()}, 1, :#{#call.payerAccountId()},
            :#{#call.at()}, :#{#call.at()}
        )
        """, nativeQuery = true)
    int insertPersonalOpen(
            @Param("call") LlmUsageRecorder.PersonalOpenCall call, @Param("costUsd") @Nullable BigDecimal costUsd);

    /** Raises an open personal call's bound to what its resend may cost, so the increment that a grant checked counts. */
    @WorkspaceAgnostic("A personal call has no workspace; the personal purse of the instance pays it")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event SET cost_bound_usd = :bound
        WHERE id = :id AND workspace_id IS NULL AND source_type = 'PERSONAL_CONVERSATION' AND call_state = 'OPEN'
            AND cost_bound_usd < :bound
        """, nativeQuery = true)
    int raisePersonalBound(@Param("id") UUID id, @Param("bound") BigDecimal bound);

    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM llm_usage_event
                        WHERE workspace_id IS NULL AND source_type = 'PRODUCT_FEEDBACK_DRAFT'
                          AND run_id = :runId AND lease_epoch = :epoch)
        """, nativeQuery = true)
    boolean hasReportDraftCall(@Param("runId") UUID runId, @Param("epoch") int epoch);

    /**
     * Settles the open calls without a run whose deadline passed: capability probes, personal AI calls and mentor
     * attempts' calls. A settled call keeps its upper bound, so a personal call still counts against both personal caps
     * at its bound, never as an unknown cost. A late measurement by call id still replaces the bound. None of these kinds
     * has a run, and {@code run_id IS NULL} lets the query use {@code idx_llm_usage_runless_open}.
     */
    @WorkspaceAgnostic(
            "Recovery settles the expired calls of capability probes, of the personal purse and of mentor attempts")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event e SET call_state='SETTLED', measurement_verification='UNVERIFIABLE',
            pricing_state='UNPRICED', cost_usd=NULL, unreported_calls=1
        WHERE e.call_state='OPEN' AND e.run_id IS NULL AND e.source_type IN ('PROBE','PERSONAL_CONVERSATION','MENTOR_ATTEMPT')
          AND e.settle_after <= clock_timestamp()
        """, nativeQuery = true)
    int settleAbandonedInstanceCalls();

    /** The call a measurement replaces, held until the measurement commits. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "SELECT e FROM LlmUsageEvent e WHERE e.id = :id AND (e.workspaceId = :workspaceId OR (e.workspaceId IS NULL AND :workspaceId IS NULL))")
    Optional<LlmUsageEvent> lockCall(@Param("id") UUID id, @Param("workspaceId") @Nullable Long workspaceId);

    /**
     * A refused step has no call to charge. Reuse its failure on this claim so a sandbox loop cannot add a row
     * per refusal. Two first refusals can race. A later refusal only moves their failure time.
     */
    @Modifying(flushAutomatically = true)
    @NativeQuery("""
        WITH previous AS (
            UPDATE llm_usage_event SET failed_at = clock_timestamp()
            WHERE workspace_id = :#{#fence.workspaceId()} AND run_id = :#{#fence.runId()}
              AND lease_epoch = :#{#fence.epoch()} AND total_calls = 0
              AND call_failure->>'kind' = :#{#failure.kind()}
            RETURNING id
        )
        INSERT INTO llm_usage_event (
            id, workspace_id, run_id, lease_epoch, job_type, source_type, source_id, source_attempt, model_kind,
            funding_source, initial_pricing_state, pricing_state, total_calls, cost_usd, started_at, ended_at, occurred_at,
            call_failure, failed_at
        ) SELECT
            :id, :#{#fence.workspaceId()}, :#{#fence.runId()}, :#{#fence.epoch()}, 'PRACTICE_REVIEW', 'REVIEW_JOB',
            :jobId, :attempt, 'CHAT', :#{#purse.name()}, 'NO_CHARGE', 'NO_CHARGE', 0, 0,
            statement_timestamp(), statement_timestamp(), statement_timestamp(),
            jsonb_build_object('kind', CAST(:#{#failure.kind()} AS text), 'status', CAST(:#{#failure.status()} AS integer)),
            clock_timestamp()
        WHERE NOT EXISTS (SELECT 1 FROM previous)
        """)
    void recordStepRefusal(
            @Param("id") UUID id,
            @Param("fence") AgentRunFence fence,
            @Param("jobId") UUID jobId,
            @Param("attempt") int attempt,
            @Param("purse") UsageFundingSource purse,
            @Param("failure") ModelCallFailure failure);

    /** Records the first failure only, including on a call whose usage was measured or settled already. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event
        SET call_failure = jsonb_build_object('kind', CAST(:kind AS text), 'status', CAST(:status AS integer)),
            failed_at = clock_timestamp()
        WHERE id = :id AND workspace_id IS NOT DISTINCT FROM :workspaceId AND call_failure IS NULL
        """, nativeQuery = true)
    int recordFailure(
            @Param("id") UUID id,
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("kind") String kind,
            @Param("status") @Nullable Integer status);

    /** Records the end of a settled call that reported no usage, so the call stays settled. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event SET ended_at = clock_timestamp()
        WHERE id = :id AND workspace_id IS NOT DISTINCT FROM :workspaceId AND ended_at IS NULL
        """, nativeQuery = true)
    int recordEnd(@Param("id") UUID id, @Param("workspaceId") @Nullable Long workspaceId);

    /** The newest failure of this claim, rather than the call that opened last. */
    @NativeQuery(value = """
        SELECT e.call_failure FROM llm_usage_event e
        WHERE e.workspace_id = :workspaceId AND e.run_id = :runId AND e.lease_epoch = :epoch
          AND e.call_failure IS NOT NULL
        ORDER BY e.failed_at DESC, e.id DESC LIMIT 1
        """)
    Optional<ModelCallFailure> latestFailure(
            @Param("workspaceId") long workspaceId, @Param("runId") UUID runId, @Param("epoch") int epoch);

    /** The last call that one attempt of a source opened. */
    Optional<LlmUsageEvent> findFirstByWorkspaceIdAndSourceTypeAndSourceIdAndSourceAttemptOrderByStartedAtDescIdDesc(
            long workspaceId, UsageSourceType sourceType, UUID sourceId, int sourceAttempt);

    /**
     * Ends one call with its measurement and nothing else; see {@link LlmUsageRecorder#complete}. A {@code null} cost
     * leaves the call unpriced. An unverifiable call is one call without reported usage.
     *
     * The measurement keeps the call's upper bound unless it found a missing price rate.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event SET call_state = 'ENDED', ended_at = COALESCE(ended_at, clock_timestamp()), input_tokens = :#{#measurement.usage().inputTokens()},
            output_tokens = :#{#measurement.usage().outputTokens()}, cache_read_tokens = :#{#measurement.usage().cacheReadTokens()},
            cache_write_tokens = :#{#measurement.usage().cacheWriteTokens()}, reasoning_tokens = :#{#measurement.usage().reasoningTokens()},
            search_units = :#{#measurement.usage().searchUnits()}, usage_provenance = 'PROXY',
            unreported_calls = CASE WHEN CAST(:#{#measurement.verification().name()} AS text) = 'UNVERIFIABLE' THEN 1 ELSE 0 END,
            measurement_verification = :#{#measurement.verification().name()},
            pricing_state = :#{#measurement.pricingState().name()},
            cost_usd = :#{#measurement.costUsd()}, cost_bound_usd = CASE WHEN :#{#measurement.keepBound()} THEN cost_bound_usd END
        WHERE id = :id AND workspace_id IS NOT DISTINCT FROM :workspaceId
        """, nativeQuery = true)
    int measure(
            @Param("id") UUID id,
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("measurement") LlmUsageRecorder.Measurement measurement);

    /** Separate from the read so its snapshot includes the call that released this lock. */
    @NativeQuery("""
        SELECT 1 FROM pg_advisory_xact_lock(hashtextextended('practice-calls:' || CAST(:jobId AS text), :workspaceId))
        """)
    int lockPracticeCalls(@Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId);

    interface PracticeWork {
        boolean getChanged();

        long getCalls();

        long getInputTokens();

        long getOutputTokens();
    }

    /**
     * The calls of one practice in this attempt, including open calls, and the input and output already measured. The
     * first call of a step fixes its practice for that attempt.
     */
    @NativeQuery("""
        SELECT coalesce(bool_or(e.review_step_id=:stepId AND e.practice_id IS DISTINCT FROM :practiceId), false) AS changed,
               count(*) FILTER (WHERE e.practice_id=:practiceId) AS calls,
               coalesce(sum(e.input_tokens + e.cache_write_tokens) FILTER (WHERE e.practice_id=:practiceId),0) AS "inputTokens",
               coalesce(sum(e.output_tokens) FILTER (WHERE e.practice_id=:practiceId),0) AS "outputTokens"
        FROM llm_usage_event e
        WHERE e.workspace_id=:workspaceId AND e.review_id=:reviewId AND e.source_id=:jobId AND e.source_type='REVIEW_JOB'
          AND e.source_attempt=:attempt
        """)
    PracticeWork practiceWork(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("jobId") UUID jobId,
            @Param("attempt") int attempt,
            @Param("stepId") UUID stepId,
            @Param("practiceId") long practiceId);

    /**
     * The calls of one review attempt on the review's own model, those without reported usage and those still open
     * included, and the output tokens and charged input tokens of the ended ones. Charged input is what the model read
     * anew, uncached input and cache writes, as the runner charges a practice's budget: cache reads are not charged.
     */
    @Query(value = """
        SELECT COALESCE(SUM(e.total_calls), 0) AS calls, COALESCE(SUM(e.output_tokens), 0) AS outputTokens,
               COALESCE(SUM(e.input_tokens + e.cache_write_tokens), 0) AS inputTokens
        FROM llm_usage_event e
        WHERE e.workspace_id = :workspaceId AND e.source_type = 'REVIEW_JOB' AND e.source_id = :jobId
          AND e.source_attempt = :attempt
        """, nativeQuery = true)
    ReviewCalls countReviewCalls(
            @Param("workspaceId") long workspaceId, @Param("jobId") UUID jobId, @Param("attempt") int attempt);

    /**
     * Each attempt's calls for the given reviews. Its cost counts each open or unmeasured call at its upper bound
     * ({@link #SPEND}); it is unknown while one call has neither a price nor a bound.
     */
    @Transactional(readOnly = true)
    @Query(
            value = """
                      SELECT e.review_id, e.source_id, e.source_attempt,
                             SUM(e.total_calls)::bigint AS calls,
                             SUM(e.input_tokens)::bigint AS input_tokens,
                             SUM(e.output_tokens)::bigint AS output_tokens,
                             SUM(e.reasoning_tokens)::bigint AS reasoning_tokens,
                             SUM(e.cache_read_tokens)::bigint AS cache_read_tokens,
                             SUM(e.cache_write_tokens)::bigint AS cache_write_tokens,
                    """
                    + " CASE WHEN bool_and(" + SPEND + " IS NOT NULL) THEN SUM(" + SPEND + ") END AS cost_usd,"
                    + " CASE WHEN bool_or(" + SPEND + " IS NULL) THEN 'UNPRICED'"
                    + " WHEN bool_and(e.pricing_state = 'NO_CHARGE' OR (" + BOUNDED + " AND e.cost_bound_usd = 0))"
                    + " THEN 'NO_CHARGE' ELSE 'PRICED' END AS pricing_state,"
                    + " bool_or(" + BOUNDED + ") AS includes_upper_bound"
                    + """

                        FROM llm_usage_event e
                       WHERE e.workspace_id = :workspaceId AND e.review_id = ANY(:reviewIds)
                       GROUP BY e.review_id, e.source_id, e.source_attempt
                    ORDER BY 1, 2, 3
                    """,
            nativeQuery = true)
    List<ReviewUsageRow> reviewUsage(@Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

    @Query("""
        SELECT DISTINCT new de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository$ReviewModel(e.reviewId, e.model)
        FROM LlmUsageEvent e
        WHERE e.workspaceId = :workspaceId AND e.reviewId IN :reviewIds AND e.model IS NOT NULL
        ORDER BY e.model
        """)
    List<ReviewModel> reviewModels(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    record ReviewModel(UUID reviewId, String model) {}

    record ReviewUsageRow(
            UUID reviewId,
            UUID sourceId,
            int sourceAttempt,
            long calls,
            long inputTokens,
            long outputTokens,
            long reasoningTokens,
            long cacheReadTokens,
            long cacheWriteTokens,
            @Nullable BigDecimal costUsd,
            String pricingState,
            boolean includesUpperBound) {
        ReviewCallUsage usage() {
            return new ReviewCallUsage(
                    reviewId,
                    sourceId,
                    sourceAttempt,
                    calls,
                    inputTokens,
                    outputTokens,
                    reasoningTokens,
                    cacheReadTokens,
                    cacheWriteTokens,
                    costUsd,
                    UsagePricingState.valueOf(pricingState),
                    includesUpperBound);
        }
    }

    /**
     * What a review's calls cost, each open or unmeasured call at its upper bound ({@link #SPEND}); not priced while one
     * call has neither a price nor a bound.
     */
    @Transactional(readOnly = true)
    @Query(
            value = "SELECT COALESCE(SUM(" + SPEND + "), 0), COALESCE(bool_and(" + SPEND + " IS NOT NULL), true)"
                    + " FROM llm_usage_event e WHERE e.workspace_id = :workspaceId AND e.review_id = :reviewId",
            nativeQuery = true)
    ReviewSpend reviewSpend(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /**
     * The mean of what each of these reviews cost ({@link #SPEND}). A review without a call does not count, and one call
     * of {@link #UNKNOWN} cost leaves the mean unknown.
     */
    @Transactional(readOnly = true)
    @Query(
            value = "WITH costs AS (SELECT SUM(" + SPEND + ") AS cost, bool_or(" + UNKNOWN + ") AS unknown"
                    + " FROM llm_usage_event e WHERE e.workspace_id = :workspaceId"
                    + " AND e.review_id = ANY(CAST(:reviewIds AS uuid[])) GROUP BY e.review_id)"
                    + " SELECT CASE WHEN bool_or(unknown) THEN NULL ELSE avg(cost) END FROM costs",
            nativeQuery = true)
    @Nullable
    BigDecimal meanReviewCost(@Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

    /** The calls that one attempt of a source opened at {@code attempt}, open or ended, measured or not. */
    @Query(value = """
        SELECT COUNT(*) FROM llm_usage_event e
        WHERE e.workspace_id = :workspaceId AND e.source_type = :sourceType AND e.source_id = :sourceId
          AND e.source_attempt = :attempt
        """, nativeQuery = true)
    long countAttemptCalls(
            @Param("workspaceId") long workspaceId,
            @Param("sourceType") String sourceType,
            @Param("sourceId") UUID sourceId,
            @Param("attempt") int attempt);

    /**
     * What one attempt's ended calls of a source cost; {@code null} when it made no call or one of its calls has no
     * price.
     */
    @Query(value = """
        SELECT CASE WHEN bool_or(e.pricing_state = 'UNPRICED') THEN NULL ELSE SUM(e.cost_usd) END
        FROM llm_usage_event e
        WHERE e.workspace_id = :workspaceId AND e.source_type = :sourceType AND e.source_id = :sourceId
          AND e.source_attempt = :attempt
        """, nativeQuery = true)
    @Nullable
    BigDecimal sumAttemptCost(
            @Param("workspaceId") long workspaceId,
            @Param("sourceType") String sourceType,
            @Param("sourceId") UUID sourceId,
            @Param("attempt") int attempt);

    interface ReviewCalls {
        long getCalls();

        long getOutputTokens();

        long getInputTokens();
    }

    /**
     * The runs ({@link #UNPRICED_RUNS}) that a spend total leaves out in part, because one of their rows has neither a
     * price nor an upper bound, so the blind spot is visible.
     *
     * <p>Reads {@code pricing_state}, not {@code cost_usd IS NULL}: a CHECK constraint keeps the two together, and the
     * state column is what {@link #existsUnpricedInstanceFunded}, the read that blocks, reads too.
     */
    @Query(
            value = "SELECT "
                    + UNPRICED_RUNS
                    + " FROM llm_usage_event e WHERE e.workspace_id = :workspaceId AND"
                    + " e.occurred_at >= :from AND e.occurred_at < :to",
            nativeQuery = true)
    long countUnpricedRuns(
            @Param("workspaceId") Long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    String REPRICE_CANDIDATES =
            "SELECT new de.tum.cit.aet.hephaestus.aimodels.usage.UnpricedLedgerRow(e.id, e.workspaceId, e.model,"
                    + " e.fundingSource, e.inputTokens, e.outputTokens, e.cacheReadTokens, e.cacheWriteTokens, e.searchUnits,"
                    + " e.appliedPriceId, e.appliedWorkspaceModelId, e.measurementVerification, e.initialPricingState,"
                    + " e.appliedPer1mInputUsd, e.appliedPer1mOutputUsd, e.appliedPer1mCacheReadUsd, e.appliedPer1mCacheWriteUsd) FROM LlmUsageEvent e WHERE"
                    + " e.pricingState ="
                    + " de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState.UNPRICED AND e.measurementVerification ="
                    + " de.tum.cit.aet.hephaestus.aimodels.usage.MeasurementVerification.VERIFIED AND e.unreportedCalls = 0 AND"
                    + " (e.inputTokens > 0 OR e.outputTokens > 0 OR e.cacheReadTokens > 0 OR e.cacheWriteTokens > 0)";

    String OLDEST_FIRST = " ORDER BY e.occurredAt, e.id";

    /**
     * Every ended UNPRICED row with a verified measurement, no unreported calls and at least one billable token, in
     * every month and across all workspaces — the repricing pass's work list. Incomplete usage is unknown spend that no
     * rate repairs, so it is never selected and cannot hold a page against the rows behind it. A partial index holds
     * exactly these rows.
     *
     * <p>Ordered oldest first so a backlog is cleared in the order it accumulated, and paged because one catalogue gap
     * can leave a month's worth of rows behind it.
     */
    @WorkspaceAgnostic("Repricing pass enumerates the instance's unpriced spend across all tenants")
    @Query(REPRICE_CANDIDATES + OLDEST_FIRST)
    List<UnpricedLedgerRow> findUnpriced(Pageable pageable);

    /** The rows of {@link #findUnpriced} that this instance price was frozen on, so completing it can price them. */
    @WorkspaceAgnostic("An instance price can cover verified calls from multiple workspaces")
    @Query(REPRICE_CANDIDATES
            + " AND e.fundingSource = de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource.INSTANCE"
            + " AND e.initialPricingState = de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState.PRICED"
            + " AND e.appliedPriceId = :priceId AND e.searchUnits = 0" + OLDEST_FIRST)
    List<UnpricedLedgerRow> findUnpricedForPrice(@Param("priceId") long priceId, Pageable pageable);

    /** {@link #findUnpriced} after a row of an earlier pass, so rows that stay unpriced cannot hold every pass. */
    @WorkspaceAgnostic("Repricing pass enumerates the instance's unpriced spend across all tenants")
    @Query(REPRICE_CANDIDATES + " AND (e.occurredAt > :afterAt OR (e.occurredAt = :afterAt AND e.id > :afterId))"
            + OLDEST_FIRST)
    List<UnpricedLedgerRow> findUnpricedAfter(
            @Param("afterAt") Instant afterAt, @Param("afterId") UUID afterId, Pageable pageable);

    /**
     * Prices only complete UNPRICED measurements, without changing token counts or the funding source.
     * Frozen charges are immutable; concurrent repricers can price a row only once. The cost and the decision to
     * price were taken from {@code priced}'s measurement: its tokens and its search units, which no price covers. A
     * row a late call remeasured since in any of them is left for the next pass, which reads the new measurement.
     */
    @WorkspaceAgnostic("ID-based price repair; the event id comes from the cross-tenant repricing enumeration")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE llm_usage_event SET cost_usd = :costUsd, pricing_state = :#{#price.pricingState().name()},"
                    + " applied_price_id = :#{#price.appliedPriceId()}, applied_workspace_model_id ="
                    + " :#{#price.appliedWorkspaceModelId()}, applied_per_1m_input_usd = :#{#price.per1mInputUsd()},"
                    + " applied_per_1m_output_usd = :#{#price.per1mOutputUsd()}, applied_per_1m_cache_read_usd ="
                    + " :#{#price.per1mCacheReadUsd()}, applied_per_1m_cache_write_usd = :#{#price.per1mCacheWriteUsd()}"
                    + " WHERE id = :id AND pricing_state = 'UNPRICED' AND measurement_verification = 'VERIFIED' AND"
                    + " unreported_calls = 0 AND (input_tokens > 0 OR output_tokens > 0 OR cache_read_tokens > 0 OR"
                    + " cache_write_tokens > 0) AND input_tokens = :#{#priced.inputTokens()} AND output_tokens ="
                    + " :#{#priced.outputTokens()} AND cache_read_tokens = :#{#priced.cacheReadTokens()} AND"
                    + " cache_write_tokens = :#{#priced.cacheWriteTokens()} AND search_units ="
                    + " :#{#priced.searchUnits()}",
            nativeQuery = true)
    int applyResolvedPrice(
            @Param("id") UUID id,
            @Param("costUsd") BigDecimal costUsd,
            @Param("price") LlmPriceSnapshot price,
            @Param("priced") UnpricedLedgerRow priced);

    /**
     * What turns the instance verdict from WITHIN into UNVERIFIABLE: a row that {@link #SPEND} cannot count, as it
     * has neither a price nor an upper bound ({@link #UNKNOWN}).
     */
    @Query(
            value = "SELECT EXISTS(SELECT 1 FROM llm_usage_event e WHERE e.workspace_id ="
                    + " :workspaceId AND e.occurred_at >= :from AND e.occurred_at < :to AND "
                    + UNKNOWN
                    + " AND e.funding_source = 'INSTANCE')",
            nativeQuery = true)
    boolean existsUnpricedInstanceFunded(
            @Param("workspaceId") Long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    /**
     * The own-provider mirror of {@link #existsUnpricedInstanceFunded}. Kept separate so each cap
     * is only ever blocked by a blind spot its own owner can clear.
     */
    @Query(
            value = "SELECT EXISTS(SELECT 1 FROM llm_usage_event e WHERE e.workspace_id ="
                    + " :workspaceId AND e.occurred_at >= :from AND e.occurred_at < :to AND "
                    + UNKNOWN
                    + " AND e.funding_source = 'WORKSPACE')",
            nativeQuery = true)
    boolean existsUnpricedWorkspaceFunded(
            @Param("workspaceId") Long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    /**
     * Any own-provider ledger row in the window, whatever its price. A confirmed $0.00 row counts.
     */
    @Query(
            value = "SELECT EXISTS(SELECT 1 FROM llm_usage_event e WHERE e.workspace_id ="
                    + " :workspaceId AND e.occurred_at >= :from AND e.occurred_at < :to AND"
                    + " e.funding_source = 'WORKSPACE')",
            nativeQuery = true)
    boolean existsWorkspaceFunded(
            @Param("workspaceId") Long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    @Query(
            value = "SELECT " + OWN_PROVIDER_CONNECTED + " FROM workspace w WHERE w.id = :workspaceId",
            nativeQuery = true)
    boolean isOwnProviderConnected(@Param("workspaceId") Long workspaceId);

    /**
     * The spend of a month in each purse, read in one statement: the confirmed cost ({@link #CONFIRMED}), and the calls
     * that count at their upper bound ({@link #BOUNDED}) with their bounds. Confirmed cost plus the bounds is the sum
     * of the retained charges. No call can be in both.
     */
    @Query(
            value = "SELECT COALESCE(SUM(" + CONFIRMED + ") FILTER (WHERE e.funding_source = 'INSTANCE'), 0)"
                    + " AS instanceConfirmedUsd,"
                    + " COUNT(*) FILTER (WHERE " + BOUNDED + " AND e.funding_source = 'INSTANCE') AS instanceCalls,"
                    + " COALESCE(SUM(e.cost_bound_usd) FILTER (WHERE " + BOUNDED
                    + " AND e.funding_source = 'INSTANCE'), 0) AS instanceUpperBoundUsd,"
                    + " COALESCE(SUM(" + CONFIRMED + ") FILTER (WHERE e.funding_source = 'WORKSPACE'), 0)"
                    + " AS ownProviderConfirmedUsd,"
                    + " COUNT(*) FILTER (WHERE " + BOUNDED + " AND e.funding_source = 'WORKSPACE') AS ownProviderCalls,"
                    + " COALESCE(SUM(e.cost_bound_usd) FILTER (WHERE " + BOUNDED
                    + " AND e.funding_source = 'WORKSPACE'), 0) AS ownProviderUpperBoundUsd"
                    + " FROM llm_usage_event e WHERE e.workspace_id = :workspaceId AND e.occurred_at >= :from"
                    + " AND e.occurred_at < :to",
            nativeQuery = true)
    MonthSpend aggregateSpend(
            @Param("workspaceId") Long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    interface MonthSpend {
        BigDecimal getInstanceConfirmedUsd();

        long getInstanceCalls();

        BigDecimal getInstanceUpperBoundUsd();

        BigDecimal getOwnProviderConfirmedUsd();

        long getOwnProviderCalls();

        BigDecimal getOwnProviderUpperBoundUsd();
    }

    /** A provider alias may refer to several models. Use the catalog identity frozen at the call. */
    @Query(value = """
        SELECT CASE WHEN e.applied_workspace_model_id IS NULL THEN 'SHARED' ELSE 'WORKSPACE' END AS scope,
          coalesce(e.applied_workspace_model_id,e.applied_instance_model_id) AS modelId,
          max(e.model) AS model, date_trunc('day',e.occurred_at,'UTC') AS day,
          CASE WHEN q.kind='TRIAL' THEN 'CALIBRATION'
             WHEN e.job_type='MODEL_CAPABILITY_PROBE' THEN 'TEST'
             WHEN a.kind IN ('REVIEW_COMPOSE','TURN','ANSWER','FEEDBACK')
                OR e.source_type IN ('CONVERSATION_TURN','MENTOR_ATTEMPT') THEN 'MENTORING'
             WHEN q.kind IS NOT NULL OR e.job_type='PRACTICE_REVIEW' THEN 'REVIEW' ELSE 'OTHER' END AS operation,
          sum(e.input_tokens) AS inputTokens, sum(e.output_tokens) AS outputTokens,
          sum(e.cache_read_tokens) AS cacheReadTokens, sum(e.cache_write_tokens) AS cacheWriteTokens,
          count(*) FILTER (WHERE e.ended_at>=e.started_at) AS timedCalls,
          sum(e.total_calls) AS calls, count(e.call_failure) AS failures,
          avg(extract(epoch FROM e.ended_at-e.started_at)) FILTER (WHERE e.ended_at>=e.started_at) AS meanSeconds,
          coalesce(sum(\s""" + CONFIRMED + """
          ),0) AS costUsd, bool_or(e.pricing_state='UNPRICED') AS incompleteCost
        FROM llm_usage_event e
        LEFT JOIN review q ON q.workspace_id=e.workspace_id AND q.id=e.review_id
        LEFT JOIN agent_run a ON a.workspace_id=e.workspace_id AND a.id=e.run_id
        WHERE e.workspace_id=:workspaceId AND e.occurred_at>=:since AND e.occurred_at<:until
          AND e.call_state='ENDED' AND e.funding_source IN ('INSTANCE','WORKSPACE')
          AND (e.applied_workspace_model_id IS NOT NULL OR e.applied_instance_model_id IS NOT NULL)
        GROUP BY e.applied_workspace_model_id,e.applied_instance_model_id,4,5 ORDER BY 4,1,2,5
        """, nativeQuery = true)
    List<RecentModel> recentModels(long workspaceId, Instant since, Instant until);

    interface RecentModel {
        @Nullable
        String getModel();

        Instant getDay();

        String getOperation();

        long getInputTokens();

        long getOutputTokens();

        long getCacheReadTokens();

        long getCacheWriteTokens();

        long getTimedCalls();

        String getScope();

        long getModelId();

        long getCalls();

        long getFailures();

        @Nullable
        BigDecimal getMeanSeconds();

        BigDecimal getCostUsd();

        boolean getIncompleteCost();
    }

    @Query(
            value =
                    "SELECT CASE WHEN q.kind='TRIAL' THEN 'CALIBRATION' ELSE e.job_type END AS jobType, COALESCE(SUM(e.cost_usd) FILTER (WHERE"
                            + " e.pricing_state = 'PRICED' AND e.funding_source = 'INSTANCE'), 0) AS"
                            + " pricedTotalCostUsd, COALESCE(SUM(e.cost_usd) FILTER (WHERE"
                            + " e.pricing_state = 'PRICED' AND e.funding_source = 'WORKSPACE'), 0) AS"
                            + " byoTotalCostUsd, "
                            + UNPRICED_RUNS
                            + " AS unpricedEventCount, SUM(e.input_tokens) AS inputTokens,"
                            + " SUM(e.output_tokens) AS outputTokens, SUM(e.cache_read_tokens) AS"
                            + " cacheReadTokens, SUM(e.cache_write_tokens) AS cacheWriteTokens,"
                            + " SUM(e.reasoning_tokens) AS reasoningTokens, SUM(e.total_calls) AS totalCalls, "
                            + RUNS
                            + " AS events FROM llm_usage_event e LEFT JOIN review q ON q.workspace_id=e.workspace_id AND q.id=e.review_id WHERE e.workspace_id ="
                            + " :workspaceId AND e.occurred_at >= :from AND e.occurred_at < :to"
                            + " GROUP BY 1 ORDER BY pricedTotalCostUsd DESC",
            nativeQuery = true)
    List<JobTypeAggregate> aggregateByJobType(
            @Param("workspaceId") Long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    @Query(
            value = "SELECT (e.occurred_at AT TIME ZONE 'UTC')::date AS day,"
                    + " COALESCE(SUM(e.cost_usd) FILTER (WHERE e.pricing_state = 'PRICED' AND"
                    + " e.funding_source = 'INSTANCE'), 0) AS pricedTotalCostUsd,"
                    + " COALESCE(SUM(e.cost_usd) FILTER (WHERE e.pricing_state = 'PRICED' AND"
                    + " e.funding_source = 'WORKSPACE'), 0) AS byoTotalCostUsd, "
                    + UNPRICED_RUNS
                    + " AS unpricedEventCount, "
                    + RUNS
                    + " AS events FROM llm_usage_event e WHERE e.workspace_id ="
                    + " :workspaceId AND e.occurred_at >= :from AND e.occurred_at < :to"
                    + " GROUP BY day ORDER BY day",
            nativeQuery = true)
    List<DailyAggregate> aggregateByDay(
            @Param("workspaceId") Long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    @Query(
            value =
                    "SELECT e.funding_source AS funding, e.model AS model, date_trunc('day', e.occurred_at, 'UTC') AS day,"
                            + " CASE WHEN q.kind='TRIAL' THEN 'CALIBRATION' WHEN a.kind IN ('REVIEW_COMPOSE','TURN','ANSWER','FEEDBACK')"
                            + " OR e.source_type IN ('CONVERSATION_TURN','MENTOR_ATTEMPT') THEN 'MENTORING'"
                            + " WHEN q.kind IS NOT NULL THEN 'REVIEW' ELSE 'OTHER' END AS operation,"
                            + " CASE WHEN :details AND (q.audience='OPERATIONAL' OR q.kind='TRIAL' OR q.id IS NULL) THEN coalesce(v.name, p.slug) END AS practice,"
                            + " CASE WHEN :details AND q.audience='OPERATIONAL' THEN q.item_kind END AS itemKind,"
                            + " CASE WHEN :details AND q.audience='OPERATIONAL' AND q.kind IN ('ITEM','SCAN') THEN q.id END AS reviewId,"
                            + " SUM(" + CONFIRMED
                            + ") FILTER (WHERE :details AND a.stop_reason IN ('FAILED','ATTEMPTS_EXHAUSTED','DEADLINE')) AS failedUsd,"
                            + " SUM(" + CONFIRMED
                            + ") FILTER (WHERE :details AND a.stop_reason='CANCELLED') AS cancelledUsd,"
                            + " COALESCE(SUM("
                            + CONFIRMED
                            + "), 0) AS confirmedUsd, COUNT(*) FILTER (WHERE " + UNKNOWN + " OR " + BOUNDED
                            + ") AS unmeasured, SUM(e.input_tokens) AS inputTokens, SUM(e.output_tokens) AS outputTokens,"
                            + " SUM(e.cache_read_tokens) AS cacheReadTokens, SUM(e.cache_write_tokens) AS cacheWriteTokens,"
                            + " SUM(e.reasoning_tokens) AS reasoningTokens FROM llm_usage_event e LEFT JOIN review q ON q.workspace_id=e.workspace_id AND q.id=e.review_id"
                            + " LEFT JOIN agent_run a ON a.workspace_id=e.workspace_id AND a.id=e.run_id"
                            + " LEFT JOIN practice p ON :details AND p.workspace_id=e.workspace_id AND p.id=e.practice_id"
                            + " LEFT JOIN practice_version v ON v.workspace_id=p.workspace_id AND v.practice_id=p.id AND v.id=p.current_version_id"
                            + " WHERE e.workspace_id=:workspaceId AND e.occurred_at>=:from"
                            + " AND e.occurred_at<:to GROUP BY 1,2,3,4,5,6,7 ORDER BY 3,4,1,2,5,6,7",
            nativeQuery = true)
    List<PeriodModel> periodModels(long workspaceId, Instant from, Instant to, boolean details);

    interface PeriodModel {
        @Nullable
        String getPractice();

        @Nullable
        String getItemKind();

        @Nullable
        UUID getReviewId();

        @Nullable
        BigDecimal getFailedUsd();

        @Nullable
        BigDecimal getCancelledUsd();

        Instant getDay();

        String getOperation();

        String getFunding();

        @Nullable
        String getModel();

        BigDecimal getConfirmedUsd();

        long getUnmeasured();

        long getInputTokens();

        long getOutputTokens();

        long getCacheReadTokens();

        long getCacheWriteTokens();

        long getReasoningTokens();
    }

    String REPORT_MONTH = "(CAST(:from AS timestamptz) AT TIME ZONE 'UTC')::date";
    String LIVE_MONTH = REPORT_MONTH + " = date_trunc('month', statement_timestamp() AT TIME ZONE 'UTC')::date";

    /**
     * Historical reports count retained rows. Current totals also include spend that predates the retention cutoff.
     * A purged workspace has calls but no budget, so its calls give the current totals too.
     */
    @Query(
            value = "SELECT w.id AS workspaceId, w.slug AS workspaceSlug, w.display_name AS"
                    + " displayName, shared.monthly_usd AS monthlyBudgetUsd,"
                    + " own.monthly_usd AS byoMonthlyBudgetUsd,"
                    + " shared.origin AS instanceUnlimitedOrigin,"
                    + " own.origin AS ownProviderUnlimitedOrigin,"
                    + " CASE WHEN " + LIVE_MONTH + " AND shared.month_start = " + REPORT_MONTH
                    + " THEN shared.confirmed_usd ELSE COALESCE(SUM(" + CONFIRMED
                    + ") FILTER (WHERE e.funding_source = 'INSTANCE'), 0) END AS pricedTotalCostUsd,"
                    + " CASE WHEN " + LIVE_MONTH + " AND own.month_start = " + REPORT_MONTH
                    + " THEN own.confirmed_usd ELSE COALESCE(SUM(" + CONFIRMED
                    + ") FILTER (WHERE e.funding_source = 'WORKSPACE'), 0) END AS byoTotalCostUsd,"
                    + " CASE WHEN " + LIVE_MONTH + " AND own.month_start = " + REPORT_MONTH
                    + " THEN own.unknown_calls ELSE COUNT(e.id) FILTER (WHERE " + UNKNOWN
                    + " AND e.funding_source = 'WORKSPACE') END > 0 AS hasUnpricedByoUsage,"
                    + " CASE WHEN " + LIVE_MONTH + " AND shared.month_start = " + REPORT_MONTH
                    + " THEN shared.unknown_calls ELSE COUNT(e.id) FILTER (WHERE " + UNKNOWN
                    + " AND e.funding_source = 'INSTANCE') END > 0 AS hasUnpricedInstanceUsage,"
                    + " CASE WHEN " + LIVE_MONTH + " AND shared.month_start = " + REPORT_MONTH
                    + " THEN shared.unmeasured_calls ELSE COUNT(e.id) FILTER (WHERE " + BOUNDED
                    + " AND e.funding_source = 'INSTANCE') END AS instanceUnmeasuredCalls,"
                    + " CASE WHEN " + LIVE_MONTH + " AND shared.month_start = " + REPORT_MONTH
                    + " THEN shared.upper_bound_usd ELSE COALESCE(SUM(e.cost_bound_usd) FILTER (WHERE " + BOUNDED
                    + " AND e.funding_source = 'INSTANCE'), 0) END AS instanceUpperBoundUsd,"
                    + " CASE WHEN " + LIVE_MONTH + " AND own.month_start = " + REPORT_MONTH
                    + " THEN own.unmeasured_calls ELSE COUNT(e.id) FILTER (WHERE " + BOUNDED
                    + " AND e.funding_source = 'WORKSPACE') END AS ownProviderUnmeasuredCalls,"
                    + " CASE WHEN " + LIVE_MONTH + " AND own.month_start = " + REPORT_MONTH
                    + " THEN own.upper_bound_usd ELSE COALESCE(SUM(e.cost_bound_usd) FILTER (WHERE " + BOUNDED
                    + " AND e.funding_source = 'WORKSPACE'), 0) END AS ownProviderUpperBoundUsd,"
                    + " COALESCE(BOOL_OR(e.funding_source = 'WORKSPACE'), false)"
                    + " OR COALESCE((" + LIVE_MONTH + " AND own.month_start = " + REPORT_MONTH
                    + " AND (own.confirmed_usd > 0 OR own.unmeasured_calls > 0 OR own.unknown_calls > 0)), false) AS"
                    + " hasByoUsage, "
                    + OWN_PROVIDER_CONNECTED
                    + " AS ownProviderConnected, "
                    + RUNS
                    + " AS events FROM workspace w"
                    + " LEFT JOIN LATERAL public.llm_workspace_budgets(w.id,NULL) shared ON shared.workspace_id = w.id AND shared.purse = 'INSTANCE'"
                    + " LEFT JOIN LATERAL public.llm_workspace_budgets(w.id,NULL) own ON own.workspace_id = w.id AND own.purse = 'WORKSPACE'"
                    + " LEFT JOIN llm_usage_event e ON"
                    + " e.workspace_id = w.id AND e.occurred_at >= :from AND e.occurred_at"
                    + " < :to WHERE w.kind = 'TEAM' GROUP BY w.id, w.slug, w.display_name,"
                    + " shared.monthly_usd,  shared.origin,  shared.month_start,  shared.confirmed_usd,  shared.upper_bound_usd,  shared.unmeasured_calls,  shared.unknown_calls,  own.monthly_usd,  own.origin,  own.month_start,  own.confirmed_usd,  own.upper_bound_usd,  own.unmeasured_calls,  own.unknown_calls ORDER BY"
                    + " pricedTotalCostUsd DESC",
            nativeQuery = true)
    List<WorkspaceAggregate> aggregateByWorkspace(@Param("from") Instant from, @Param("to") Instant to);

    interface JobTypeAggregate {
        String getJobType();

        BigDecimal getPricedTotalCostUsd();

        BigDecimal getByoTotalCostUsd();

        long getUnpricedEventCount();

        long getInputTokens();

        long getOutputTokens();

        long getCacheReadTokens();

        long getCacheWriteTokens();

        long getReasoningTokens();

        long getTotalCalls();

        long getEvents();
    }

    interface DailyAggregate {
        LocalDate getDay();

        BigDecimal getPricedTotalCostUsd();

        BigDecimal getByoTotalCostUsd();

        long getUnpricedEventCount();

        long getEvents();
    }

    interface WorkspaceAggregate {
        Long getWorkspaceId();

        String getWorkspaceSlug();

        String getDisplayName();

        @Nullable
        BigDecimal getMonthlyBudgetUsd();

        @Nullable
        BigDecimal getByoMonthlyBudgetUsd();

        /** {@code ADMIN} or {@code UPGRADE} when the shared-model budget has no limit; null otherwise. */
        @Nullable
        String getInstanceUnlimitedOrigin();

        /** The same for the budget of the workspace's own provider. */
        @Nullable
        String getOwnProviderUnlimitedOrigin();

        BigDecimal getPricedTotalCostUsd();

        BigDecimal getByoTotalCostUsd();

        boolean isHasUnpricedInstanceUsage();

        boolean isHasUnpricedByoUsage();

        long getInstanceUnmeasuredCalls();

        BigDecimal getInstanceUpperBoundUsd();

        long getOwnProviderUnmeasuredCalls();

        BigDecimal getOwnProviderUpperBoundUsd();

        boolean isHasByoUsage();

        boolean isOwnProviderConnected();

        long getEvents();
    }
}
