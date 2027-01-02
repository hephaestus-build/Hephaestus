package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import org.springframework.modulith.NamedInterface;

/** The names also identify deliveries that wait in the publication registry. */
public final class ConnectionLifecycleEvent {
    private ConnectionLifecycleEvent() {}

    /** Only the first checks of a connection need to distinguish its activation from a recovery. */
    public record Activated(
            long connectionId,
            long workspaceId,
            @ContentFree IntegrationKind kind) {}

    /** The last owner erased the data that the workspace kept after the connection ended. */
    @NamedInterface(name = "connection", propagate = false)
    public record DataErased(long connectionId, long workspaceId) {}

    /** A replacement ends the old connection but keeps access to the work of the tool. */
    @NamedInterface(name = "connection", propagate = false)
    public record Deactivated(
            long connectionId,
            long workspaceId,
            @ContentFree IntegrationKind kind,
            long generation,
            boolean accessEnded) {}
}
