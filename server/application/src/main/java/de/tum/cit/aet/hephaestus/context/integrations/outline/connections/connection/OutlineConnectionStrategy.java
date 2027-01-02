package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
 * <p>{@link #initiate} asks nothing of Outline: {@link OutlineTokenCheck} confirms the key and names the Outline
 * workspace, for a new connection as for a new key. A workspace holds one connection for each Outline workspace.
 *
 * <p>After a disconnect the durable resource removal deletes the webhook subscription. The Outline API key
 * itself is revoked from the owner's settings.
 */
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@Component
public class OutlineConnectionStrategy implements ConnectionStrategy {

    private final OutlineOriginPolicy originPolicy;

    public OutlineConnectionStrategy(OutlineOriginPolicy originPolicy) {
        this.originPolicy = originPolicy;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public ConnectInitiation.CheckToken initiate(InitiateRequest request) {
        String serverUrl = Objects.requireNonNull(request.serverUrl());
        String token = Objects.requireNonNull(request.token());
        if (!originPolicy.allows(serverUrl)) {
            throw new InvalidInputException(
                    "This Outline address is not approved on this instance. Ask your instance operator to approve it.");
        }
        return new ConnectInitiation.CheckToken(new TokenCheck.Question(serverUrl, token, null, List.of()));
    }

    @Override
    public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
        return Set.of(ProviderStep.REVOKE_API_KEY);
    }
}
