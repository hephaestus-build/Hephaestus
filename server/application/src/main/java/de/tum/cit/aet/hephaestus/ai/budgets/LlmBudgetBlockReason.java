package de.tum.cit.aet.hephaestus.ai.budgets;

import org.springframework.modulith.NamedInterface;

/**
 * Why one purse's cap refuses further LLM spend — the per-purse component of AI Models' budget decision, shared by
 * every enforcement gate so each applies the same verdict while picking its own wording. Neither of the first two
 * blocks is reachable for an uncapped purse.
 */
@NamedInterface(name = "catalog", propagate = false)
public enum LlmBudgetBlockReason {
    NONE,
    EXHAUSTED,
    UNPRICED_USAGE_BLOCKED,
    /** Nobody chose the purse's monthly budget yet, and the call is paid. A free model's call is never refused. */
    NOT_CHOSEN,
    /** The limit of the organization is reached, or its spend cannot be checked. It covers every purse of a workspace. */
    ORGANIZATION_LIMIT,
}
