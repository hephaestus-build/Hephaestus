package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The domain side of an {@link AgentRunKind} whose runs {@link AgentRunAuthority} rechecks for a workspace. */
@NamedInterface(name = "runs", propagate = false)
public sealed interface RecheckedRunHandler extends AgentRunHandler permits RunOwner, WorkspaceRunHandler {
    /**
     * A recheck refused the run's work, and the run ends with {@link AgentRunStopReason#AUTHORITY_CHANGED}. A kind that
     * records a cause of its own overrides this.
     *
     * @param cause what every reader of the work may learn. Null for a cause that is private to one person, and for a
     *     workspace that is paused or closing
     */
    default void refused(AgentRunRef run, int lastEpoch, ServingAnswer.@Nullable EndReason cause) {
        ended(run, lastEpoch, AgentRunStopReason.AUTHORITY_CHANGED);
    }
}
