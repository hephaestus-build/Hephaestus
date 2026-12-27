package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/**
 * The domain side of an {@link AgentRunKind} whose runs do work in a workspace, for people that a recheck asks about. A
 * {@link RunOwner} answers the recheck itself instead.
 */
@NamedInterface(name = "runs", propagate = false)
public non-sealed interface WorkspaceRunHandler extends RecheckedRunHandler {

    /**
     * The work that a run in a workspace does, and for whom, so that a recheck can ask whether it may go on. It names a
     * person for every kind of work that has one. Empty when the run's domain row is gone: the run then does not go on.
     */
    Optional<Members.Work> work(AgentRunRef run);
}
