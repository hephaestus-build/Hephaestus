package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
public interface ConnectionProvisioning {
    /** Adds a verified group to an existing workspace. The workspace keeps its membership source. */
    long addSource(long workspaceId, ConnectionConfig config, String displayName, String token, String correlationId);

    /** Records the verified account of the installation while the caller holds its workspace. */
    void recordInstallationRoot(long workspaceId, ConnectionConfig config, InstalledAccount account);
}
