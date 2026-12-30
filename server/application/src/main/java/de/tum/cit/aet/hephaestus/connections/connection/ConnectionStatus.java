package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Map;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** Connection status for setup, sync and monitoring. No credential leaves this reader. */
@NamedInterface(name = "connection", propagate = false)
public interface ConnectionStatus {
    /** Confirmed source paths by connection ID for the repository proof gauges. */
    Map<Long, String> activeSourcePaths();

    /**
     * Whether the active connection of this kind has a stored token. The workspace itself can be suspended.
     *
     * @throws CredentialUnreadableException if the keys of this server cannot read the token
     */
    boolean hasToken(long workspaceId, IntegrationKind kind);

    /** Whether this active connection has a stored token, also while the workspace is suspended. */
    boolean hasToken(long workspaceId, long connectionId);

    /** The number of the active connection of this tool. {@link ConnectionLocks#shareActive} asks again before a write. */
    Optional<Long> findActiveId(long workspaceId, IntegrationKind kind);

    /** Whether the connection stores a webhook. A disconnected one keeps its webhooks until they are removed. */
    boolean hasWebhook(long workspaceId, long connectionId);
}
