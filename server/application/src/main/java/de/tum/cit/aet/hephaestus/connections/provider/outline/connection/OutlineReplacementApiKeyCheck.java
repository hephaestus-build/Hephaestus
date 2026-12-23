package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.ReplacementCredentialCheck;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.outline.credential.OutlineApiKeyClient;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Outline must accept the key, and the key must belong to the connected Outline workspace: a key of another one would read another
 * wiki into this mirror.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
class OutlineReplacementApiKeyCheck implements ReplacementCredentialCheck {

    private static final Logger log = LoggerFactory.getLogger(OutlineReplacementApiKeyCheck.class);

    private final OutlineApiKeyClient outline;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public void requireAccess(
            WorkspaceConnectionRef connection, @Nullable String serverUrl, @Nullable Long groupId, String token) {
        if (serverUrl == null || serverUrl.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This connection names no Outline server. Disconnect it, then connect Outline again.");
        }
        OutlineIdentity identity;
        try {
            identity = outline.validateToken(serverUrl, token);
        } catch (OutlineApiException e) {
            switch (e.getCause() instanceof WebClientResponseException wire
                    ? wire.getStatusCode().value()
                    : 0) {
                case 401 -> throw refused("Outline does not accept this key. Check that you copied all of it.", e);
                case 403 ->
                    throw refused("Outline refused this key for reading. Give the key read access to the API.", e);
                default -> throw unconfirmed(connection, e);
            }
        } catch (ThrottleException e) {
            throw unconfirmed(connection, e);
        }
        if (!identity.teamId().equals(connection.providerAccountId())) {
            throw refused(
                    "This key belongs to another Outline workspace. Use a key of the connected Outline workspace.",
                    null);
        }
    }

    private static ResponseStatusException unconfirmed(WorkspaceConnectionRef connection, RuntimeException cause) {
        log.warn("Outline key check failed: workspaceId={}", connection.workspaceId());
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "Outline did not confirm this key, so Hephaestus kept the stored one. Try again in a moment.",
                cause);
    }

    private static ResponseStatusException refused(String reason, @Nullable OutlineApiException cause) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason, cause);
    }
}
