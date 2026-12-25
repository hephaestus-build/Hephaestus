package de.tum.cit.aet.hephaestus.agentruns.run.call;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Whether an attempt may make a model call now. Every answer is read again for each call. */
public interface AttemptCallScope extends CallOwner {
    /** The band of the call in its pool; empty when the work that the attempt does no longer exists. */
    Optional<AgentRunBand> band(CallAttempt attempt);

    /** Whether the claim that made the call still holds the attempt. */
    boolean holds(CallAttempt attempt);

    /**
     * Why the call may not go to {@code model}, or null when it may. A read that fails throws: it is no refusal, and
     * the call is not sent.
     */
    @Nullable
    Refusal refusal(CallAttempt attempt, ModelTarget model);

    /**
     * The proxy refused a call of the attempt with {@link Refusal#TEAM_AI_NOT_PERMITTED}. Call it outside a
     * transaction: what the owner ends here commits on its own.
     */
    default void teamWorkRefused(CallAttempt attempt) {}

    /**
     * The proxy refused a call of the attempt with {@link Refusal#INPUTS_OUTDATED}, so the owner puts the work back for
     * an attempt that captures it again. Call it outside a transaction, as {@link #teamWorkRefused}.
     */
    default void inputsOutdated(CallAttempt attempt) {}

    enum Refusal {
        /** An AI choice, or the workspace's routing, does not permit the model for this work. */
        AI_CHOICE,
        /** No team AI rule lets a model read the work, whatever its members chose. */
        TEAM_AI_NOT_PERMITTED,
        /** A capture now would no longer copy what the call reads. The attempt ends, and another one captures again. */
        INPUTS_OUTDATED,
        /** As {@link #INPUTS_OUTDATED}, for work that captures nothing again: it ends without this call. */
        INPUTS_GONE
    }
}
