package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The stored credential of a workspace's source-control connection. {@link SourceConnections} answers every question
 * that needs no credential.
 */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public interface SourceCredentials {
    /**
     * For a request to the provider: the connection and its token. Empty also when the workspace is suspended or purged,
     * which must not call the provider. An unreadable credential leaves the caller's transaction usable.
     */
    Optional<SourceAccess> withToken(long workspaceId);

    /** Reads the same credential for restore without recording a change in credential health. */
    Optional<SourceAccess> withReadOnlyToken(long workspaceId);

    /** Whether requests of the workspace still run on this connection and this credential. */
    boolean isCurrent(long workspaceId, ConnectionFencingToken fencingToken);

    /** The stored token. The workspace itself can be suspended. */
    Optional<BearerToken> findActiveBearerToken(long workspaceId, IntegrationKind kind);

    /**
     * Validates the destination before it reads the token from the same row. It gets the server as the connection stores
     * it, and null rejects the destination. The workspace
     * itself can be suspended.
     */
    Optional<BearerConnection> findActiveBearerConnection(
            long workspaceId, IntegrationKind kind, Function<String, @Nullable String> destination);

    @NamedInterface(name = "connection", propagate = false)
    record BearerConnection(String serverUrl, BearerToken bearer) {}
}
