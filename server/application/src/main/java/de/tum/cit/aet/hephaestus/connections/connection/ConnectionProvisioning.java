package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
public interface ConnectionProvisioning {
    /**
     * Connects a new workspace with a token. It must not have a connection to this tool yet.
     */
    void withToken(long workspaceId, ConnectionConfig config, String displayName, String token, String correlationId);
}
