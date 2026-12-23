package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.outline.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Outline connection lifecycle strategy.
 *
 * <p>Outline uses an API-key paste flow (no OAuth round-trip). The admin enters:
 * <ul>
 *   <li>the server address — Outline Cloud {@code https://app.getoutline.com} or a self-hosted host
 *   <li>the token — an Outline API key (a key of a dedicated bot user is recommended)
 * </ul>
 *
 * <p>{@link #initiate} validates the token by calling {@code auth.info} through the SSRF-guarded
 * client and returns {@link ConnectInitiation.Install} immediately — the resolved team id
 * becomes the Connection's instance key. The database lets a workspace hold one Outline connection at a time.
 *
 * <p>After a disconnect the durable resource removal deletes the webhook subscription. The Outline API key
 * itself is revoked from the owner's settings.
 */
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@Component
public class OutlineConnectionStrategy implements ConnectionStrategy {

    private static final Logger log = LoggerFactory.getLogger(OutlineConnectionStrategy.class);

    private final OutlineApiKeyClient outlineApiClient;
    private final OutlineOriginPolicy originPolicy;

    public OutlineConnectionStrategy(OutlineApiKeyClient outlineApiClient, OutlineOriginPolicy originPolicy) {
        this.outlineApiClient = outlineApiClient;
        this.originPolicy = originPolicy;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public ConnectInitiation.Install initiate(InitiateRequest request) {
        String serverUrl = Objects.requireNonNull(request.serverUrl());
        String token = Objects.requireNonNull(request.token());
        if (!originPolicy.allows(serverUrl)) {
            throw new InvalidInputException(
                    "This Outline address is not approved on this instance. Ask your instance operator to approve it.");
        }
        // Validates the token AND the (admin-supplied) server URL through the SSRF guard before anything
        // is persisted. A bad token or unreachable/blocked host throws, surfacing a structured error.
        OutlineIdentity identity = outlineApiClient.validateToken(serverUrl, token);
        log.info("Outline connect: validated token for team={} on {}", identity.teamId(), serverUrl);
        // The token is held in memory only for this call; the caller encrypts and persists it.
        var config = new OutlineConfig(serverUrl, identity.teamId());
        return new ConnectInitiation.Install(new BearerToken(token, null), config);
    }

    @Override
    public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
        return Set.of(ProviderStep.REVOKE_API_KEY);
    }
}
