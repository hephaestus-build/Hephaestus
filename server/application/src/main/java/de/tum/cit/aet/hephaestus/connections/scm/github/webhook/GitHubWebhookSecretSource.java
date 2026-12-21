package de.tum.cit.aet.hephaestus.connections.scm.github.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.WebhookSecretSource;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * GitHub adapter for {@link WebhookSecretSource}. GitHub Apps share a single
 * app-wide signing secret across all installations, so the scope is
 * {@link Scope#APP_GLOBAL} and the secret is read from
 * {@code hephaestus.webhook.secret}. GitHub signs with one secret at a time, so
 * {@code hephaestus.webhook.previous-secret} is accepted beside it while an operator rotates.
 *
 * <p>Returns an empty list when the secret is unconfigured; the verifier
 * upstream surfaces this as an "invalid: missing-secret" reject rather than crashing,
 * so dev environments without a configured secret degrade gracefully.
 */
@Component
public class GitHubWebhookSecretSource implements WebhookSecretSource {

    private final WebhookProperties webhookProperties;

    public GitHubWebhookSecretSource(WebhookProperties webhookProperties) {
        this.webhookProperties = webhookProperties;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Scope scope() {
        return Scope.APP_GLOBAL;
    }

    @Override
    public List<byte[]> getSecrets(SecretLookup lookup) {
        String current = webhookProperties.secret();
        if (current == null || current.isBlank()) {
            return List.of();
        }
        String previous = webhookProperties.previousSecret();
        return previous == null
                ? List.of(current.getBytes(StandardCharsets.UTF_8))
                : List.of(current.getBytes(StandardCharsets.UTF_8), previous.getBytes(StandardCharsets.UTF_8));
    }
}
