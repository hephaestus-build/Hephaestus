package de.tum.cit.aet.hephaestus.agentruns.metrics;

public final class AgentMetrics {
    public static final String AGENT_JOB_RETENTION_DELETED = "agent.job.retention.deleted";
    public static final String AGENT_JOB_RETENTION_STRIPPED = "agent.job.retention.stripped";

    public static final String EVIDENCE_RECONCILE_LAST_SUCCESS = "evidence.reconcile.last.success";
    public static final String EVIDENCE_RECONCILE_FAILURES = "evidence.reconcile.failures";
    public static final String LLM_BUDGET_ALERT_FAILURE = "llm.budget.alert.failure";
    /**
     * Dispatch grants of personal model calls, by {@code result}: {@code granted} or the refusal's reason in lower case.
     * A steady {@code unbounded} means that the server sends calls without a valid bound; any {@code unknown_spend}
     * means that a personal call of this month has an unknown cost, which stops every personal call.
     */
    public static final String LLM_PERSONAL_GRANTS = "llm.personal.grants";
    /**
     * Ended model calls, by {@code provider} (the slug of an instance connection, or {@code workspace_owned}) and
     * {@code outcome} ({@code finished}, {@code throttled}, {@code failed} or {@code refused}).
     */
    public static final String LLM_PROVIDER_CALLS_ENDED = "llm.provider.calls.ended";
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
    public static final String LLM_USAGE_COST_CLAMPED = "llm.usage.cost.clamped";
    public static final String LLM_USAGE_REPRICE_FAILURE = "llm.usage.reprice.failure";
    public static final String LLM_USAGE_REPRICE_UNRESOLVED = "llm.usage.reprice.unresolved";
    public static final String LLM_USAGE_UNCOSTED = "llm.usage.uncosted";
    public static final String LLM_USAGE_UNVERIFIABLE = "llm.usage.unverifiable";
    public static final String CONVERSATION_TURN_COMPLETED = "conversation.turn.completed";
    public static final String CONVERSATION_TURN_COST = "conversation.turn.cost";
    public static final String CONVERSATION_TURN_DURATION = "conversation.turn.duration";
    public static final String AGENT_RUN_FIRST_TOKEN = "agent.run.first_token";
    public static final String CONVERSATION_TURN_RETRIED = "conversation.turn.retried";

    private AgentMetrics() {}
}
