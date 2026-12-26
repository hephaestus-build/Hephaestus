package de.tum.cit.aet.hephaestus.agentruns.metrics;

public final class AgentMetrics {
    public static final String AGENT_JOB_BUDGET_HELD = "agent.job.budget.held";
    public static final String AGENT_JOB_BUDGET_REFUSED = "agent.job.budget.refused";
    public static final String AGENT_JOB_COMPOSITION_STOPPED = "agent.job.composition.stopped";

    /**
     * How long a review waited for the answer whether it may go on, by {@code form} ({@code plain}, or {@code held} for
     * a send or a start) and {@code answer} ({@code go}, {@code busy}, {@code wait}, {@code end}, {@code failed}).
     */
    public static final String AGENT_REVIEW_PERMISSION = "agent.review.permission";

    public static final String AGENT_JOB_COMPOSITION_INPUTS_READ = "agent.job.composition.inputs.read";
    public static final String AGENT_JOB_DURATION = "agent.job.duration";
    public static final String AGENT_JOB_INFRA_RETRY_REQUEUED = "agent.job.infra.retry.requeued";
    public static final String AGENT_JOB_MODEL_REFUSED = "agent.job.model.refused";
    public static final String AGENT_JOB_SERVER_ERROR = "agent.job.server.error";
    public static final String AGENT_JOB_RETENTION_DELETED = "agent.job.retention.deleted";
    public static final String AGENT_JOB_RETENTION_STRIPPED = "agent.job.retention.stripped";
    public static final String AGENT_JOB_STAGE_DURATION = "agent.job.stage.duration";
    public static final String AGENT_JOB_TOTAL = "agent.job.total";
    /** Sealed reviews by what the seal did with the work-place handoff: {@code outcome} and {@code reason}. */
    public static final String AGENT_JOB_WORK_PLACE_HANDOFF = "agent.job.work_place_handoff";
    /** Seals by the producer that they chose and why: {@code producer} and {@code reason}. */
    public static final String AGENT_JOB_FEEDBACK_PRODUCER = "agent.job.feedback_producer";

    public static final String AGENT_RUN_REAPED = "agent.run.reaped";
    /** Runs that have not ended, by kind, band, state and hold; the sampler's gauge. */
    public static final String AGENT_RUN_RUNS = "agent.run.runs";
    /** Queued runs with no hold whose {@code available_at} has passed, by kind and band. */
    public static final String AGENT_RUN_DUE = "agent.run.due";
    /** Seconds since the oldest due run of the kind and band became due; 0 when none is due. */
    public static final String AGENT_RUN_OLDEST_DUE_AGE_SECONDS = "agent.run.oldest_due_age_seconds";
    /** Sampler passes that failed; the gauges kept their last values. */
    public static final String AGENT_RUN_SAMPLER_FAILURE = "agent.run.sampler.failure";
    /** From a run's {@code available_at} to its claim, by kind and band; recorded after the claim committed. */
    public static final String AGENT_RUN_CLAIM_WAIT = "agent.run.claim.wait";
    /**
     * Claims that could not start their run and deferred it, by kind and reason: {@code locked} while a lifecycle write
     * holds its domain row, {@code model_pool} while its model pool has no room for another review.
     */
    public static final String AGENT_RUN_DEFERRED = "agent.run.deferred";
    /**
     * Due measuring reviews that the last dispatch pass held for their model pool, by pool and reason: {@code starting}
     * while a started sandbox of the pool has not claimed its run, {@code admitted} after the pass admitted one,
     * {@code full}, {@code congested} or {@code spacing}.
     */
    public static final String AGENT_REVIEW_POOL_HELD = "agent.review.pool.held";
    /** Seconds that the oldest starting sandbox of each pool has kept the pool's place; 0 when none does. */
    public static final String AGENT_REVIEW_POOL_STARTING_AGE_SECONDS = "agent.review.pool.starting_age_seconds";
    /** From a measuring review's submission to its first admission by its model pool, by pool. */
    public static final String AGENT_REVIEW_POOL_ADMISSION_WAIT = "agent.review.pool.admission.wait";

    public static final String EVIDENCE_RECONCILE_LAST_SUCCESS = "evidence.reconcile.last.success";
    public static final String EVIDENCE_RECONCILE_FAILURES = "evidence.reconcile.failures";
    public static final String AGENT_RUN_REAPER_FIRST_FAILURE = "agent.run.reaper.first.failure.timestamp.seconds";
    public static final String AGENT_RUN_REAPER_FAILURE = "agent.run.reaper.failure";
    /**
     * Sandboxes taken back, by reason: {@code expired}, {@code start_limit}, {@code held} for a review sandbox whose
     * subject's runs are all held, {@code idle}, {@code lost} for a ready sandbox whose claim is gone, {@code finished}
     * for a live sandbox whose claim reports that its Pod exited, or {@code orphan}.
     */
    public static final String AGENT_SANDBOX_REAPED = "agent.sandbox.reaped";
    /** Sandbox rows by kind, state and claim phase ({@code running}, {@code finished} or {@code missing}). */
    public static final String AGENT_SANDBOX_SANDBOXES = "agent.sandbox.sandboxes";
    /** Ticks or claim deletes of the sandbox reaper that failed; each is tried again on the next tick. */
    public static final String AGENT_SANDBOX_REAPER_FAILURE = "agent.sandbox.reaper.failure";
    /** Dispatch passes that failed to request a due run's sandbox; each is tried again at the next pass. */
    public static final String AGENT_SANDBOX_DISPATCH_FAILURE = "agent.sandbox.dispatch.failure";
    /** Live sandboxes that the server took back before the reaper would, by reason: {@code unisolated}. */
    public static final String AGENT_SANDBOX_REVOKED = "agent.sandbox.revoked";
    /** Sandboxes whose claim the server deleted, by {@code kind} and by how the sandbox ended ({@code reason}). */
    public static final String AGENT_SANDBOX_ENDED = "agent.sandbox.ended";

    public static final String AGENT_PI_ENVELOPE_MISMATCH = "agent.pi.envelope.mismatch";
    public static final String AGENT_PI_RESULT_PARSE_FAILURE = "agent.pi.result.parse.failure";
    public static final String AGENT_REVIEW_PRACTICE_COVERAGE_ELIGIBLE = "agent.review.practice.coverage.eligible";
    public static final String AGENT_REVIEW_PRACTICE_COVERAGE_EVALUATED = "agent.review.practice.coverage.evaluated";
    /** Ended review jobs that a settlement pass could not settle. A job that keeps failing counts in each pass. */
    public static final String AGENT_REVIEW_SETTLEMENT_FAILURES = "agent.review.settlement.failures";

    public static final String AGENT_REVIEW_ZERO_EVALUATED = "agent.review.zero.evaluated";
    public static final String AGENT_REVIEW_LAST_ZERO_EVALUATED_TIMESTAMP_SECONDS =
            "agent.review.last_zero_evaluated.timestamp_seconds";
    public static final String AGENT_REVIEW_PRACTICE_COVERAGE_RATIO = "agent.review.practice.coverage.ratio";
    public static final String AGENT_REVIEW_PRACTICE_SCRIPTS = "agent.review.practice_scripts";
    public static final String ATTEMPT_KEY_SYNC_FAILURES = "attempt.key.sync.failures";
    public static final String ATTEMPT_TOKEN_VERIFY = "attempt.token.verify";
    public static final String LLM_BUDGET_ALERT_FAILURE = "llm.budget.alert.failure";
    /**
     * Dispatch grants of personal model calls, by {@code result}: {@code granted} or the refusal's reason in lower case.
     * A steady {@code unbounded} means that the server sends calls without a valid bound; any {@code unknown_spend}
     * means that a personal call of this month has an unknown cost, which stops every personal call.
     */
    public static final String LLM_PERSONAL_GRANTS = "llm.personal.grants";
    /**
     * This UTC month's calls of unknown cost, by {@code source}: {@code personal_conversation} or {@code probe}. One
     * personal call of unknown cost refuses every personal call until a trusted measurement prices it.
     */
    public static final String LLM_USAGE_UNKNOWN_COST_CALLS = "llm.usage.unknown.cost.calls";

    /**
     * Enabled models that practice reviews and the mentor run on and that reviews cannot require to call their tool, by
     * {@code state} ({@code unknown}: no test finished; {@code unsupported}: the model rejects a required tool) and
     * {@code scope} ({@code instance} or {@code workspace}). Such a review lets the model decide, which is less reliable.
     */
    public static final String LLM_REVIEW_MODELS_UNFORCED_TOOL_CHOICE = "llm.review.models.unforced.tool.choice";

    public static final String LLM_BUDGET_BLOCKED = "llm.budget.blocked";
    public static final String LLM_BUDGET_EXHAUSTED = "llm.budget.exhausted";
    public static final String LLM_POOL_COOLDOWN_ACTIVE = "llm.pool.cooldown.active";
    /** GenAI semantic conventions v1.41.1: from the request after the pool's grant to a served stream's first event. */
    public static final String GEN_AI_CLIENT_TIME_TO_FIRST_CHUNK = "gen_ai.client.operation.time_to_first_chunk";

    public static final String GEN_AI_CLIENT_OPERATION_DURATION = "gen_ai.client.operation.duration";
    public static final String GEN_AI_CLIENT_CALLS = "gen_ai.client.calls";
    public static final String GEN_AI_CLIENT_TOKENS = "gen_ai.client.tokens";

    public static final String LLM_POOL_FIRST_TOKEN_BASELINE = "llm.pool.first.token.baseline";
    public static final String LLM_POOL_FIRST_TOKEN_BASELINE_RESETS = "llm.pool.first.token.baseline.resets";
    public static final String LLM_POOL_LIMIT = "llm.pool.limit";
    public static final String LLM_POOL_LIMIT_DECREASES = "llm.pool.limit.decreases";
    public static final String LLM_POOL_PERMITS_GRANTED = "llm.pool.permits.granted";
    public static final String LLM_POOL_UPSTREAM_ABSORBED = "llm.pool.upstream.absorbed";
    public static final String LLM_POOL_UPSTREAM_BUCKET_REACHED = "llm.pool.upstream.bucket_reached";
    public static final String LLM_POOL_WAITERS = "llm.pool.waiters";
    public static final String LLM_POOL_LEASE_RENEWAL_FAILURES = "llm.pool.lease.renewal.failures";
    public static final String LLM_POOL_PERMITS_EXPIRED = "llm.pool.permits.expired";
    public static final String LLM_POOL_PERMIT_ABANDONED = "llm.pool.permit.abandoned";
    public static final String LLM_POOL_PERMIT_WAIT = "llm.pool.permit.wait";
    public static final String LLM_POOL_PERMITS_ACTIVE = "llm.pool.permits.active";
    public static final String LLM_POOL_SELF_FENCE_CANCELLED = "llm.pool.self_fence.cancelled";
    public static final String LLM_POOL_UPSTREAM_THROTTLED = "llm.pool.upstream.throttled";
    public static final String LLM_PROXY_ERRORS = "llm.proxy.errors";
    public static final String LLM_PROXY_REFUSED = "llm.proxy.refused";
    public static final String LLM_PROXY_UPSTREAM_STALLED = "llm.proxy.upstream.stalled";
    public static final String LLM_PROXY_STREAM_USAGE_UNSUPPORTED = "llm.proxy.stream.usage.unsupported";
    public static final String LLM_PROXY_USAGE_ACCUMULATE_FAILURE = "llm.proxy.usage.accumulate.failure";
    public static final String LLM_PROXY_USAGE_MISSING = "llm.proxy.usage.missing";
    public static final String LLM_PROXY_USAGE_UNPARSEABLE = "llm.proxy.usage.unparseable";
    public static final String LLM_USAGE_COST_CLAMPED = "llm.usage.cost.clamped";
    public static final String LLM_USAGE_REPRICE_FAILURE = "llm.usage.reprice.failure";
    public static final String LLM_USAGE_REPRICE_UNRESOLVED = "llm.usage.reprice.unresolved";
    public static final String LLM_USAGE_UNCOSTED = "llm.usage.uncosted";
    public static final String LLM_USAGE_UNVERIFIABLE = "llm.usage.unverifiable";
    public static final String CONVERSATION_TURN_COMPLETED = "conversation.turn.completed";
    public static final String CONVERSATION_TURN_COST = "conversation.turn.cost";
    public static final String CONVERSATION_TURN_DURATION = "conversation.turn.duration";
    public static final String AGENT_RUN_FIRST_TOKEN = "agent.run.first_token";
    public static final String CONVERSATION_TURN_STARTED = "conversation.turn.started";
    public static final String CONVERSATION_TURN_RETRIED = "conversation.turn.retried";
    public static final String CONVERSATION_TURN_QUEUED = "conversation.turn.queued";
    public static final String CONVERSATION_TURN_QUEUE_WAIT = "conversation.turn.queue_wait";
    public static final String CONVERSATION_TURN_CLAIM_FAILURE = "conversation.turn.claim.failure";
    public static final String CONVERSATION_LIVE_STREAMS = "conversation.live.streams";
    public static final String CONVERSATION_LIVE_READ_FAILURES = "conversation.live.read.failures";
    public static final String SANDBOX_GATEWAY_CONNECTIONS = "sandbox.gateway.connections";
    public static final String SANDBOX_GATEWAY_CONNECTIONS_LIMIT = "sandbox.gateway.connections.limit";
    public static final String SANDBOX_GATEWAY_LIMITER_ERRORS = "sandbox.gateway.limiter.errors";
    /** Requests that the gateway refused itself, tagged by {@code reason}. */
    public static final String SANDBOX_GATEWAY_REFUSED = "sandbox.gateway.refused";

    public static final String SANDBOX_GATEWAY_REQUESTS = "sandbox.gateway.requests";
    public static final String SANDBOX_GATEWAY_REQUEST_SIZE = "sandbox.gateway.request.size";

    private AgentMetrics() {}
}
