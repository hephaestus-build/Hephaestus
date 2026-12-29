package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The domain side of an {@link AgentRunKind} whose owner decides with one rule whether a run may start, and before each
 * step whether it may go on. A read that fails throws: it is no answer, so nothing starts and nothing is sent.
 */
@NamedInterface(name = "runs", propagate = false)
public non-sealed interface RunOwner extends RecheckedRunHandler {
    /** Whether the run may start or go on now. It takes no lock, so the answer can change right after it. */
    Answer mayGo(AgentRunRef run);

    /**
     * As {@link #mayGo}, and the answer holds until the caller's transaction ends. It waits for no lock: a row or a
     * fence that another transaction holds answers {@link ServingAnswer.WaitReason#BUSY}. It says nothing about the
     * caller's attempt, so the caller compares its attempt after this. Requires a transaction.
     */
    Answer mayGoHeld(AgentRunRef run);

    @NamedInterface(name = "runs", propagate = false)
    sealed interface Answer {}

    /** @param models the kinds of model that may serve the run; never empty */
    @NamedInterface(name = "runs", propagate = false)
    record Go(Set<DataHandlingTier> models) implements Answer {
        public Go {
            models = Set.copyOf(models);
            if (models.isEmpty()) throw new IllegalArgumentException("A run that may go on needs a kind of model");
        }
    }

    /** The run may not go on now, and its owner can answer otherwise later. */
    @NamedInterface(name = "runs", propagate = false)
    record Wait(ServingAnswer.WaitReason reason) implements Answer {}

    /**
     * The run may never go on.
     *
     * @param cause what every reader of the work may learn; null when the cause is private or the work is gone
     */
    @NamedInterface(name = "runs", propagate = false)
    record End(ServingAnswer.@Nullable EndReason cause) implements Answer {}
}
