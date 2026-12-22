package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Admin surface behind the Outline connection endpoints, scoped to the kind-specific credential
 * concern (the token health probe and the key replacement). The health snapshot and manual "sync now" trigger live in the
 * unified sync-observability API: {@code OutlineConnectionSyncStateProvider} (read) and
 * {@code OutlineIntegrationSyncRunner} (manual trigger); the per-connection job guard in
 * {@code SyncJobService} owns in-flight de-duplication.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineConnectionAdminService {

    private static final Logger log = LoggerFactory.getLogger(OutlineConnectionAdminService.class);

    private final OutlineConnectionResolver resolver;
    private final OutlineTokenClient apiClient;

    public OutlineConnectionAdminService(OutlineConnectionResolver resolver, OutlineTokenClient apiClient) {
        this.resolver = resolver;
        this.apiClient = apiClient;
    }

    /**
     * Probes the stored API token against Outline: {@code auth.info} answers whether the token is still
     * accepted at all, and {@code apiKeys.list} — when the token may see its own key — adds the name,
     * expiry and last-use Outline keeps for it. A rejected token yields {@code accepted=false} rather
     * than an error: "your token no longer works" is exactly the answer the admin card came to ask.
     * An outage or a rate limit says nothing about the token, so it stays an error.
     */
    public OutlineTokenStatusDTO tokenStatus(long workspaceId) {
        var install = resolver.require(workspaceId);
        String serverUrl = install.serverUrl();
        // A missing key is not a refusal by Outline.
        String token = install.requireToken();
        try {
            install.grant().call(resolver, () -> apiClient.validateToken(serverUrl, token));
        } catch (OutlineApiException e) {
            if (!refusesToken(e)) {
                throw e;
            }
            log.debug("outline.admin: token probe rejected for workspaceId={}: {}", workspaceId, e.toString());
            return new OutlineTokenStatusDTO(false, null, null, null, null);
        }
        return install.grant().call(resolver, () -> acceptedTokenStatus(workspaceId, serverUrl, token));
    }

    private static boolean refusesToken(OutlineApiException e) {
        return e.getCause() instanceof WebClientResponseException wire
                && (wire.getStatusCode().value() == 401 || wire.getStatusCode().value() == 403);
    }

    /** The state of a key that Outline accepts, with the metadata that Outline lets the key read about itself. */
    private OutlineTokenStatusDTO acceptedTokenStatus(long workspaceId, String serverUrl, String token) {
        try {
            return apiClient
                    .describeToken(serverUrl, token)
                    .map(d -> new OutlineTokenStatusDTO(true, d.name(), d.last4(), d.expiresAt(), d.lastActiveAt()))
                    .orElseGet(() -> new OutlineTokenStatusDTO(true, null, null, null, null));
        } catch (OutlineApiException e) {
            // The token is accepted (auth.info passed); only the metadata probe faltered — a flaky
            // apiKeys.list must not turn a healthy token into a 502. Treat it like the 403 case:
            // token accepted, metadata unavailable.
            log.debug(
                    "outline.admin: token accepted but metadata probe failed for workspaceId={}: {}",
                    workspaceId,
                    e.toString());
            return new OutlineTokenStatusDTO(true, null, null, null, null);
        }
    }
}
