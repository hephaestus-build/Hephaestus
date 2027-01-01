package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
public interface ConnectionProvisioning {
    /** Adds a verified group to an existing workspace. The workspace keeps its membership source. */
    long addSource(long workspaceId, ConnectionConfig config, String displayName, String token, String correlationId);

    /** Records the verified account of the installation while the caller holds its workspace. */
    void recordInstallationRoot(long workspaceId, ConnectionConfig config, InstalledAccount account);

    /**
     * The workspace is connected to the own account of an erased person. Its purge erases the login that names it and
     * its connections of this kind. The erasure itself can miss the workspace: it finds workspaces by the login, which
     * it removes. An organization's workspace keeps its name. Repeating the call changes nothing.
     */
    void leaveLoginToPurge(long workspaceId, IntegrationKind kind);
}
