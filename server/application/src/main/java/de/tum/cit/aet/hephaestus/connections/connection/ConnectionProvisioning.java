package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import org.jspecify.annotations.Nullable;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
public interface ConnectionProvisioning {
    /**
     * Connects a new workspace with a token. It must not have a connection to this tool yet.
     */
    void withToken(long workspaceId, ConnectionConfig config, String displayName, String token, String correlationId);

    /**
     * Connects the workspace to the installation of our app that {@code config} names, and ends every other active
     * connection of that kind. An active connection to the installation stays active with its own settings. It only
     * takes a new name.
     *
     * @return whether this call activated the connection
     * @throws IllegalStateException if a person ended the connection to this installation
     * @throws org.springframework.web.server.ResponseStatusException if the removal of the installation at the provider
     *     is still unresolved
     */
    boolean withInstallation(
            long workspaceId, ConnectionConfig config, @Nullable String displayName, String correlationId);
}
