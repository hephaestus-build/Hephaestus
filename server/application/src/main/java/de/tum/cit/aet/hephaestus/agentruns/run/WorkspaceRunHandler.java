package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The domain side of an {@link AgentRunKind} whose runs do work in a workspace, for people that a recheck asks about. */
@NamedInterface(name = "runs", propagate = false)
public interface WorkspaceRunHandler extends AgentRunHandler {

    /**
     * The work that a run in a workspace does, and for whom, so that a recheck can ask whether it may go on. It names a
     * person for every kind of work that has one. Empty when the run's domain row is gone: the run then does not go on.
     */
    Optional<Members.Work> work(AgentRunRef run);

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
