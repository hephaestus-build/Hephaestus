package de.tum.cit.aet.hephaestus.agentruns.run;

import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The scope and id of a run. Only a {@link AgentRunFence} writes for its holder. */
@NamedInterface(name = "runs", propagate = false)
public record AgentRunRef(UUID id, long workspaceId) {
    /** The instance scope on the gateway and in native query parameters. Its stored workspace is NULL. */
    public static final long INSTANCE_SCOPE = 0;
}
