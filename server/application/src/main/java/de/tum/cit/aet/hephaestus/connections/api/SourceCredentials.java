package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The stored credential of a workspace's GitHub or GitLab connection. {@link SourceConnections} answers every question
 * that needs no credential.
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

    /** Whether requests of the workspace still run on this connection and this credential. */
    boolean isCurrent(long workspaceId, ConnectionGrant grant);

    /** The credential of the App or of the token. The workspace itself can be suspended. */
    Optional<CredentialBundle> gitHubCredential(long workspaceId, long appId);

    /** The stored token. The workspace itself can be suspended. */
    Optional<BearerToken> findActiveBearerToken(long workspaceId, IntegrationKind kind);

    /**
     * Validate the destination before reading the token from the same row. Null rejects the destination. The workspace
     * itself can be suspended.
     */
    Optional<BearerConnection> findActiveBearerConnection(
            long workspaceId, IntegrationKind kind, Function<String, @Nullable String> destination);

    record BearerConnection(String serverUrl, BearerToken bearer) {}
}
