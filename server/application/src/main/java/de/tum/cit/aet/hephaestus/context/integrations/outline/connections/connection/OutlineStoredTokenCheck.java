package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTokenStateDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.Throttled;
import de.tum.cit.aet.hephaestus.context.connections.integrations.StoredTokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineKeys;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Outline creates and deletes a key only in a session of a person, never for a key. So an admin replaces a key by hand,
 * and this answer lets them do it before the key expires.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class OutlineStoredTokenCheck implements StoredTokenCheck {

    private static final Logger log = LoggerFactory.getLogger(OutlineStoredTokenCheck.class);
    private static final String NO_ANSWER = "Outline did not answer about this key";

    private final OutlineConnectionResolver resolver;
    private final OutlineApiKeyClient apiClient;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    /**
     * {@code auth.info} says whether Outline accepts the key, and {@code apiKeys.list} adds what the key may read about
     * itself.
     */
    @Override
    public Answer check(long workspaceId, long connectionId) {
        var grant = resolver.require(workspaceId, connectionId);
        String serverUrl = grant.serverUrl();
        // A missing key is not a refusal by Outline.
        String token = resolver.keyOf(grant)
                .orElseThrow(() -> new EntityNotFoundException("Outline connection", Long.toString(connectionId)))
                .token();
        try {
            var identity = OutlineKeys.Attempt.call(resolver, grant, () -> apiClient.validateToken(serverUrl, token));
            if (!grant.teamId().equals(identity.teamId()))
                return new Answer.Known(new ConnectionTokenStateDTO(false, null, null, null, null, null));
            if (identity.activeOwner().isEmpty())
                return new Answer.Unknown(
                        new TokenCheck.Answer.Unanswered("Outline did not confirm an active account for this key"));
        } catch (OutlineApiException e) {
            log.debug("Outline did not confirm a stored key: connectionId={}, error={}", connectionId, e.toString());
            return refusesToken(e)
                    ? new Answer.Known(new ConnectionTokenStateDTO(false, null, null, null, null, null))
                    : new Answer.Unknown(new TokenCheck.Answer.Unanswered(NO_ANSWER));
        } catch (ThrottleException e) {
            return new Answer.Unknown(new TokenCheck.Answer.Unanswered(
                    "Outline limits requests and did not answer about this key", new Throttled(e.until())));
        }
        return new Answer.Known(
                OutlineKeys.Attempt.call(resolver, grant, () -> accepted(connectionId, serverUrl, token)));
    }

    private static boolean refusesToken(OutlineApiException e) {
        return e.getCause() instanceof WebClientResponseException wire
                && (wire.getStatusCode().value() == 401 || wire.getStatusCode().value() == 403);
    }

    private ConnectionTokenStateDTO accepted(long connectionId, String serverUrl, String token) {
        var undescribed = new ConnectionTokenStateDTO(true, null, null, null, null, null);
        try {
            return apiClient
                    .describeToken(serverUrl, token)
                    .map(d -> new ConnectionTokenStateDTO(
                            true, null, d.name(), d.last4(), d.expiresAt(), d.lastActiveAt()))
                    .orElse(undescribed);
        } catch (OutlineApiException | ThrottleException e) {
            // Outline accepted the key a moment ago, so a failed description does not make it an unknown one.
            log.debug("Outline did not describe a key: connectionId={}, error={}", connectionId, e.toString());
            return undescribed;
        }
    }
}
