package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import org.jspecify.annotations.Nullable;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
public interface ConnectionProvisioning {
    /**
     * Connects a new workspace with its first token.
     */
    long withToken(long workspaceId, ConnectionConfig config, String displayName, String token, String correlationId);

    /** Adds a verified group to an existing workspace. The workspace keeps its membership source. */
    long addSource(long workspaceId, ConnectionConfig config, String displayName, String token, String correlationId);

    /**
     * Connects the workspace to the named installation. Only a verified account can replace an earlier installation
     * in {@link #recordInstallationRoot}.
     *
     * @throws IllegalStateException if a person ended the connection to this installation
     * @throws org.springframework.web.server.ResponseStatusException if the removal of the installation at the provider
     *     is still unresolved
     */
    void withInstallation(
            long workspaceId, ConnectionConfig config, @Nullable String displayName, String correlationId);

    /** Records the verified account of the installation while the caller holds its workspace. */
    void recordInstallationRoot(long workspaceId, ConnectionConfig config, InstalledAccount account, boolean created);

    /**
     * The workspace is connected to the own account of an erased person. Its purge erases the login that names it and
     * its connections of this kind. The erasure itself can miss the workspace: it finds workspaces by the login, which
     * it removes. An organization's workspace keeps its name. Repeating the call changes nothing.
     */
    void leaveLoginToPurge(long workspaceId, IntegrationKind kind);
}
