package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** Which tool an active connection is, whatever the tool can do. */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionTools {
    /** The name of the tool, as its integration declares it. Empty while the connection is not active. */
    Optional<String> find(long workspaceId, long connectionId);

    /** Whether the connection is active for this tool. It stays so until the running transaction ends. */
    boolean hold(Principal principal);
}
