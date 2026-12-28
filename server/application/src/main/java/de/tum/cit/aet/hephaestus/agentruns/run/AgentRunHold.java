package de.tum.cit.aet.hephaestus.agentruns.run;

import org.springframework.modulith.NamedInterface;

/**
 * Why a queued run waits for something its work does not control, which can be lifted before its {@code available_at}.
 * A retry's backoff is not a hold: it has only its {@code available_at}.
 */
@NamedInterface(name = "runs", propagate = false)
public enum AgentRunHold {
    /** The workspace's model budget is spent; raising the budget lifts it. */
    BUDGET,
    /** No sandbox had room for the run; it waits a growing interval for room. */
    SANDBOX_ROOM,
    /**
     * The model's pool had no room for the review when its sandbox claimed it, or the workspace ran as many trials as it
     * may. The run is not due, the claim gives the sandbox back, and the dispatch starts a new one only once the review
     * has room.
     */
    MODEL_POOL,
    /** The tool refuses this server's access to the reviewed work for now. The dispatch or the claim asks it again. */
    SOURCE,
    /**
     * The provider paused this server's access to the tool of the reviewed work, as GitHub does while its App is
     * suspended. The end of that pause lifts it. A trial also waits so while access to its saved case is paused.
     */
    SOURCE_PAUSED
}
