package de.tum.cit.aet.hephaestus.agentruns.run;

/** Why a queued run waited, as an earlier release stored it in {@code agent_run.hold_reason}. This release writes none. */
enum AgentRunHold {
    BUDGET,
    SANDBOX_ROOM,
    MODEL_POOL,
    SOURCE,
    SOURCE_PAUSED
}
