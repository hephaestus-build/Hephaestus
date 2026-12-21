package de.tum.cit.aet.hephaestus.connections.scm.github.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.WebhookSecretSource;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.platform.security.SigningSecrets;
import java.time.Clock;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * GitHub adapter for {@link WebhookSecretSource}. GitHub Apps share a single
 * app-wide signing secret across all installations, so the scope is
 * {@link Scope#APP_GLOBAL} and the secret is read from
 * {@code hephaestus.webhook.secret}. GitHub signs with one secret at a time, so
 * {@code hephaestus.webhook.previous-secret} is accepted beside it until the end time of a rotation.
 *
 * <p>Returns an empty list when the secret is unconfigured; the verifier
 * upstream surfaces this as an "invalid: missing-secret" reject rather than crashing,
 * so dev environments without a configured secret degrade gracefully.
 */
@Component
public class GitHubWebhookSecretSource implements WebhookSecretSource {

    private final @Nullable SigningSecrets secrets;

    public GitHubWebhookSecretSource(WebhookProperties properties, Clock clock) {
        String current = properties.secret();
        this.secrets = current == null || current.isBlank()
                ? null
                : new SigningSecrets(
                        "WEBHOOK_PREVIOUS_SECRET",
                        current,
                        properties.previousSecret(),
                        properties.previousSecretUntil(),
                        clock);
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
        return secrets == null ? List.of() : secrets.accepted();
    }
}
