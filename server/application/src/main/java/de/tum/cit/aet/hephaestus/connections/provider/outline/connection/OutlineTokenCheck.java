package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.outline.credential.OutlineApiKeyClient;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Outline must accept the key. For a connection that exists, the key must belong to its Outline workspace: a key of
 * another one would read another wiki into this mirror.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class OutlineTokenCheck implements TokenCheck {

    private static final Logger log = LoggerFactory.getLogger(OutlineTokenCheck.class);

    private final OutlineApiKeyClient outline;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Answer check(Question question) {
        OutlineIdentity identity;
        try {
            identity = outline.validateToken(question.serverUrl(), question.token());
        } catch (OutlineApiException e) {
            int status = e.getCause() instanceof WebClientResponseException wire
                    ? wire.getStatusCode().value()
                    : 0;
            return switch (status) {
                case 401 -> new Answer.Refused("Outline does not accept this key. Check that you copied all of it.");
                case 403 ->
                    new Answer.Refused("Outline refused this key for reading. Give the key read access to the API.");
                default -> {
                    Throwable failure = e.getCause() == null ? e : e.getCause();
                    log.warn(
                            "Outline key check failed: status={}, error={}",
                            status,
                            failure.getClass().getSimpleName());
                    yield new Answer.Unanswered("Outline did not confirm this key");
                }
            };
        } catch (ThrottleException e) {
            return new Answer.Unanswered(
                    "Outline limits requests and did not confirm this key", new ProviderReply.Throttled(e.until()));
        }
        if (question.accountId() != null && !question.accountId().equals(identity.teamId())) {
            return new Answer.Refused(
                    "This key belongs to another Outline workspace. Use a key of the connected Outline workspace.");
        }
        return new Answer.Confirmed(new OutlineConfig(question.serverUrl(), identity.teamId()));
    }
}
