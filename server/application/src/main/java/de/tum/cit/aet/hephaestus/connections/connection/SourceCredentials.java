package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.Optional;

/**
 * The stored credential of a workspace's source-control connection, for the clients of Connections. No other module gets
 * it: {@link SourceConnections} answers every question that needs no credential.
 */
@SourceControlContract
public interface SourceCredentials {
    /**
     * For a request to the provider: the connection and its token. Empty also when the workspace is suspended or purged,
     * which must not call the provider. An unreadable credential leaves the caller's transaction usable.
     */
    Optional<SourceAccess> withToken(long workspaceId);

    /** Reads the same credential for restore without recording a change in credential health. */
    Optional<SourceAccess> withReadOnlyToken(long workspaceId);
}
