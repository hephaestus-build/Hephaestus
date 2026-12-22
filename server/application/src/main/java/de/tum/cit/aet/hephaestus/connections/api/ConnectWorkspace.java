package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
public interface ConnectWorkspace {
    /**
     * Connects a new workspace with a token. It must not have a connection with this instance key yet.
     *
     * @param instanceKey what tells the connection from another one of the same tool
     */
    void withToken(
            long workspaceId,
            String instanceKey,
            ConnectionConfig config,
            String displayName,
            String token,
            String correlationId);
}
