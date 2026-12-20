package de.tum.cit.aet.hephaestus.agentruns.usage;

import org.springframework.modulith.NamedInterface;

/**
 * Why one purse's cap refuses further LLM spend — the per-purse component of AI Models' budget decision, shared by
 * every enforcement gate so each applies the same verdict while picking its own wording. Neither block is reachable
 * for an uncapped purse.
 */
@NamedInterface(name = "catalog", propagate = false)
public enum LlmBudgetBlockReason {
    NONE,
    EXHAUSTED,
    UNPRICED_USAGE_BLOCKED,
}
