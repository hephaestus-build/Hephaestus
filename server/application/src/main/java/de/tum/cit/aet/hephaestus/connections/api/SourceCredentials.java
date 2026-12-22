package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** Provider-specific credential reads. These do not require the workspace itself to be active. */
@SourceControlContract
public interface SourceCredentials {
    Optional<CredentialBundle> gitHubCredential(long workspaceId, long appId);

    Optional<BearerToken> findActiveBearerToken(long workspaceId, IntegrationKind kind);

    /** Validate the destination before reading the token from the same row. Null rejects the destination. */
    Optional<BearerConnection> findActiveBearerConnection(
            long workspaceId, IntegrationKind kind, Function<String, @Nullable String> destination);

    record BearerConnection(String serverUrl, BearerToken bearer) {}
}
