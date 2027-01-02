package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.ai.usage.run.model.ReviewCallUsage;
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
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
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
    @Transactional(propagation = Propagation.MANDATORY)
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

    @WorkspaceAgnostic("The first host receives only the monthly totals paid by the installation")
    @Query(value = """
            SELECT organization_id, confirmed_usd, upper_bound_usd, unmeasured_calls, unknown
            FROM public.llm_organization_totals(:month) ORDER BY organization_id
            """, nativeQuery = true)
    List<OrganizationTotal> organizationTotals(@Param("month") LocalDate month);

    record OrganizationTotal(
            @Nullable Long organizationId,
            BigDecimal confirmedUsd,
            BigDecimal upperBoundUsd,
            long unmeasuredCalls,
            boolean unknown) {}

    /** The shared purse is a stored total. A single payer's share uses the index on payer and month. */
    @WorkspaceAgnostic("The personal purse belongs to the current organization")
    @Query(value = """
            SELECT COALESCE(b.confirmed_usd + b.upper_bound_usd, 0) AS shared,
                   COALESCE(b.unknown_calls > 0, false) AS unknown,
                   (SELECT COALESCE(SUM(""" + SPEND + """
                   ),0) FROM llm_usage_event e WHERE e.organization_id = current_organization() AND e.workspace_id IS NULL AND e.payer_account_id = :accountId
                       AND e.source_type = 'PERSONAL_CONVERSATION' AND e.occurred_at >= :from AND e.occurred_at < :to) AS account
            FROM (VALUES (1)) singleton(id) LEFT JOIN llm_budget b
              ON b.organization_id = current_organization() AND b.workspace_id IS NULL AND b.purse = 'PERSONAL'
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
            "SELECT e.appliedInstanceModelId FROM LlmUsageEvent e WHERE e.id=:id AND e.fundingSource=de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource.INSTANCE")
    Optional<Long> findAppliedInstanceModelId(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<LlmUsageEvent> findByWorkspaceIdAndSourceIdAndRuntimeCallAndSourceAttempt(
            long workspaceId, UUID sourceId, String runtimeCall, int sourceAttempt);

    /** Reads the attempt without its lock, for a check that runs before the transaction of the call. */
    @Query("SELECT e FROM LlmUsageEvent e WHERE e.workspaceId = :workspaceId AND e.sourceId = :sourceId"
            + " AND e.runtimeCall = :runtimeCall AND e.sourceAttempt = :sourceAttempt")
    Optional<LlmUsageEvent> readRuntimeAttempt(
            @Param("workspaceId") long workspaceId,
            @Param("sourceId") UUID sourceId,
            @Param("runtimeCall") String runtimeCall,
            @Param("sourceAttempt") int sourceAttempt);

    interface Capacity {
        int getBusy();

        int getReviews();

        boolean getTurn();

        int getCalls();

        long getInputs();

        long getOutputs();
    }

    /**
     * The pool lock serializes turns. A wide Review waits once, regardless of how many branches ask.
     * Prefer the least occupied workspace, then the oldest grant in a tie. Apply the same rule to runs.
     * A provider request ends after 25 minutes at most. A call that settled without a measurement keeps
     * its cost bound, but it no longer holds a place.
     */
    @WorkspaceAgnostic("A shared pool returns aggregate use and whether the caller has the next turn")
    @Query(value = """
        WITH grants AS (
          SELECT workspace_id,source_id,review_id,occurred_at,runtime_attempt,
            call_state='OPEN' AND runtime_attempt->>'end' IS NULL
              AND (dispatched_at IS NOT NULL OR runtime_expires_at>statement_timestamp()) AS busy,
            coalesce(dispatched_at,occurred_at)>statement_timestamp()-interval '1 minute' AS recent
          FROM llm_usage_event WHERE runtime_pool_id=:pool
            AND occurred_at>statement_timestamp()-interval '28 minutes'
            AND coalesce(dispatched_at,occurred_at)>statement_timestamp()-interval '27 minutes'
        ), waiting AS (
          SELECT workspace_id,source_id,acquired_at FROM llm_call_permit
          WHERE pool_id=:pool AND state='WAITING' AND worker_id='runtime'
            AND renewed_at>statement_timestamp()-interval '8 seconds'
          UNION ALL SELECT :workspace, :run, statement_timestamp()
        ), first_in_line AS (
          SELECT w.workspace_id,w.source_id FROM waiting w
          LEFT JOIN (SELECT workspace_id,count(*) FILTER (WHERE busy) AS active,max(occurred_at) AS last_grant
            FROM grants GROUP BY workspace_id) ws USING (workspace_id)
          LEFT JOIN (SELECT workspace_id,source_id,count(*) FILTER (WHERE busy) AS active,max(occurred_at) AS last_grant
            FROM grants GROUP BY workspace_id,source_id) r USING (workspace_id,source_id)
          ORDER BY coalesce(ws.active,0), ws.last_grant NULLS FIRST, coalesce(r.active,0),
            r.last_grant NULLS FIRST, w.acquired_at, w.source_id LIMIT 1
        )
        SELECT count(*) FILTER (WHERE busy) AS busy,
          count(*) FILTER (WHERE busy AND review_id IS NOT NULL) AS reviews,
          EXISTS (SELECT FROM first_in_line WHERE workspace_id=:workspace AND source_id=:run) AS turn,
          count(*) AS calls,
          coalesce(sum(CAST(runtime_attempt->>'maxInput' AS bigint)),0) AS inputs,
          coalesce(sum(CAST(runtime_attempt->>'maxOutput' AS bigint)),0) AS outputs
        FROM grants WHERE busy OR recent
        """, nativeQuery = true)
    Capacity runtimeCapacity(long pool, long workspace, UUID run);

    @WorkspaceAgnostic("Only routing ids of expired and never dispatched grants")
    @Query("""
        select e.workspaceId as workspaceId, e.id as id from LlmUsageEvent e
        where e.runtimeCall is not null and e.callState='OPEN' and e.dispatchedAt is null
          and e.runtimeExpiresAt <= :now order by e.runtimeExpiresAt limit 100
        """)
    List<ExpiredGrant> expiredGrants(Instant now);

    interface ExpiredGrant {
        /** {@code null} for a call of the instance. */
        @Nullable
        Long getWorkspaceId();

        UUID getId();
    }

    /** The clock that owns durable call recovery deadlines. */
    @WorkspaceAgnostic("The database clock reads no workspace data")
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseClock();

    /**
     * Writes one call {@code OPEN}, dated by the database clock, which every lease compares with. Its measurement is
     * zero until the call ends; {@code costUsd} is zero for a priced or free model and {@code null} for an unpriced one.
     * The call's upper bound counts in its place ({@link #SPEND}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query(value = """
        INSERT INTO llm_usage_event (
            id, workspace_id, settle_after, initial_pricing_state, call_state, job_type, source_type, source_id, source_attempt,
            review_id, model_kind, practice_id, review_step_id, model, cost_usd, pricing_state, funding_source, applied_price_id,
            applied_workspace_model_id, applied_instance_model_id, applied_per_1m_input_usd, applied_per_1m_output_usd,
            applied_per_1m_cache_read_usd, applied_per_1m_cache_write_usd, cost_bound_usd, total_calls, started_at,
            occurred_at
        ) VALUES (
            :id, :#{#call.workspaceId()}, :#{#call.settleAfter()}, :#{#call.price().pricingState().name()}, 'OPEN', :#{#call.jobType()},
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
            @Param("call") LlmUsageEvent.OpenCall call,
            @Param("at") @Nullable Instant at,
            @Param("costUsd") @Nullable BigDecimal costUsd);

    /**
     * Writes one personal call {@code OPEN}, dated {@code at}: the grant's own clock, sampled after its locks, so the row
     * falls in the month whose caps the grant checked. The personal purse pays, and the account is its payer.
     */
    @Transactional(propagation = Propagation.MANDATORY)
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
            @Param("call") LlmUsageEvent.PersonalOpenCall call, @Param("costUsd") @Nullable BigDecimal costUsd);

    /** Raises an open personal call's bound to what its resend may cost, so the increment that a grant checked counts. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("A personal call has no workspace; the personal purse of the instance pays it")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event SET cost_bound_usd = :bound
        WHERE id = :id AND workspace_id IS NULL AND source_type = 'PERSONAL_CONVERSATION' AND call_state = 'OPEN'
            AND cost_bound_usd < :bound
        """, nativeQuery = true)
    int raisePersonalBound(@Param("id") UUID id, @Param("bound") BigDecimal bound);

    /**
     * Settles the open calls whose deadline passed: capability probes, personal AI calls, mentor
     * attempts' calls. A settled call keeps its upper bound, so a personal call still counts against both personal caps
     * at its bound, never as an unknown cost. A late measurement by call id still replaces the bound.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "Recovery settles the expired calls of capability probes, the personal purse and mentor attempts")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event e SET call_state='SETTLED', measurement_verification='UNVERIFIABLE',
            pricing_state='UNPRICED', cost_usd=NULL, unreported_calls=1
        WHERE e.call_state='OPEN' AND e.source_type IN ('PROBE','PERSONAL_CONVERSATION','MENTOR_ATTEMPT')
          AND e.settle_after <= clock_timestamp()
        """, nativeQuery = true)
    int settleAbandonedInstanceCalls();

    /**
     * Settles the open calls of these reviews at their upper bound. An open call may not stay without its review, so
     * this goes before the deletion of the reviews, under their locks: a review that is locked opens no call.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event SET call_state='SETTLED', measurement_verification='UNVERIFIABLE',
            pricing_state='UNPRICED', cost_usd=NULL, unreported_calls=1, review_id=NULL
        WHERE workspace_id = :workspaceId AND review_id IN (:reviewIds) AND call_state = 'OPEN'
            AND job_type = 'RUNTIME_REVIEW'
        """, nativeQuery = true)
    int settleCallsOfReviews(@Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    /** Detach the other receipts first. Settlement must not take another usage lock after it charges the budgets. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event SET review_id=NULL
        WHERE workspace_id=:workspaceId AND review_id IN (:reviewIds)
          AND (call_state <> 'OPEN' OR job_type <> 'RUNTIME_REVIEW')
        """, nativeQuery = true)
    void detachOtherReceipts(@Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    /** The calls of the sessions of an unclaimed account belong to the account that claimed it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("A claim joins two accounts of one person, in every workspace of their sessions")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LlmUsageEvent e SET e.sessionAccountId = :claimed WHERE e.sessionAccountId = :unclaimed")
    int absorbSessionAccount(@Param("claimed") long claimedAccountId, @Param("unclaimed") long unclaimedAccountId);

    /** The call a measurement replaces, held until the measurement commits. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "SELECT e FROM LlmUsageEvent e WHERE e.id = :id AND (e.workspaceId = :workspaceId OR (e.workspaceId IS NULL AND :workspaceId IS NULL))")
    Optional<LlmUsageEvent> lockCall(@Param("id") UUID id, @Param("workspaceId") @Nullable Long workspaceId);

    /** Records the first failure only, including on a call whose usage was measured or settled already. */
    @Transactional(propagation = Propagation.MANDATORY)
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
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE llm_usage_event SET ended_at = clock_timestamp()
        WHERE id = :id AND workspace_id IS NOT DISTINCT FROM :workspaceId AND ended_at IS NULL
        """, nativeQuery = true)
    int recordEnd(@Param("id") UUID id, @Param("workspaceId") @Nullable Long workspaceId);

    /**
     * Ends one call with its measurement and nothing else. A {@code null} cost
     * leaves the call unpriced. An unverifiable call is one call without reported usage.
     *
     * The measurement keeps the call's upper bound unless it found a missing price rate.
     */
    @Transactional(propagation = Propagation.MANDATORY)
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
            @Param("measurement") LlmUsageEvent.Measurement measurement);

    /**
     * Each attempt's calls for the given reviews. Its cost counts each open or unmeasured call at its upper bound
     * ({@link #SPEND}); it is unknown while one call has neither a price nor a bound.
     */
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
     * The mean of what each of these reviews cost ({@link #SPEND}). A review without a call does not count, and one call
     * of {@link #UNKNOWN} cost leaves the mean unknown.
     */
    @Query(
            value = "WITH costs AS (SELECT SUM(" + SPEND + ") AS cost, bool_or(" + UNKNOWN + ") AS unknown"
                    + " FROM llm_usage_event e WHERE e.workspace_id = :workspaceId"
                    + " AND e.review_id = ANY(CAST(:reviewIds AS uuid[])) GROUP BY e.review_id)"
                    + " SELECT CASE WHEN bool_or(unknown) THEN NULL ELSE avg(cost) END FROM costs",
            nativeQuery = true)
    @Nullable
    BigDecimal meanReviewCost(@Param("workspaceId") long workspaceId, @Param("reviewIds") UUID[] reviewIds);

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
            "SELECT new de.tum.cit.aet.hephaestus.ai.usage.UnpricedLedgerRow(e.id, e.workspaceId, e.model,"
                    + " e.fundingSource, e.inputTokens, e.outputTokens, e.cacheReadTokens, e.cacheWriteTokens, e.searchUnits,"
                    + " e.appliedPriceId, e.appliedWorkspaceModelId, e.measurementVerification, e.initialPricingState,"
                    + " e.appliedPer1mInputUsd, e.appliedPer1mOutputUsd, e.appliedPer1mCacheReadUsd, e.appliedPer1mCacheWriteUsd) FROM LlmUsageEvent e WHERE"
                    + " e.pricingState ="
                    + " de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState.UNPRICED AND e.measurementVerification ="
                    + " de.tum.cit.aet.hephaestus.ai.usage.MeasurementVerification.VERIFIED AND e.unreportedCalls = 0 AND"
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
            + " AND e.fundingSource = de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource.INSTANCE"
            + " AND e.initialPricingState = de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState.PRICED"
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
    @Transactional(propagation = Propagation.MANDATORY)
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
            value = "SELECT " + OWN_PROVIDER_CONNECTED + " FROM public.workspace_directory w WHERE w.id = :workspaceId",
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

    @Query(
            value = "SELECT CASE WHEN e.job_type <> 'RUNTIME_SESSION' THEN e.job_type"
                    + " WHEN e.runtime_attempt->>'role' = 'personal' THEN 'MENTORING'"
                    + " WHEN e.runtime_attempt->>'role' = 'calibration' THEN 'CALIBRATION'"
                    + " ELSE e.job_type END AS jobType, COALESCE(SUM(e.cost_usd) FILTER (WHERE"
                    + " e.pricing_state = 'PRICED' AND e.funding_source = 'INSTANCE'), 0) AS"
                    + " pricedTotalCostUsd, COALESCE(SUM(e.cost_usd) FILTER (WHERE"
                    + " e.pricing_state = 'PRICED' AND e.funding_source = 'WORKSPACE'), 0) AS"
                    + " byoTotalCostUsd, "
                    + UNPRICED_RUNS
                    + " AS unpricedEventCount, SUM(e.input_tokens) AS inputTokens,"
                    + " SUM(e.output_tokens) AS outputTokens, SUM(e.cache_read_tokens) AS"
                    + " cacheReadTokens, SUM(e.cache_write_tokens) AS cacheWriteTokens,"
                    + " SUM(e.total_calls) AS totalCalls, "
                    + RUNS
                    + " AS events FROM llm_usage_event e WHERE e.workspace_id ="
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
                    + " AS events FROM public.workspace_directory w"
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
