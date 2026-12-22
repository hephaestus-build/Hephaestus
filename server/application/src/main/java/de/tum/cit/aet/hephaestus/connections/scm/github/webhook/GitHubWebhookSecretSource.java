package de.tum.cit.aet.hephaestus.connections.scm.github.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.WebhookSecretSource;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.platform.security.SigningSecrets;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * GitHub adapter for {@link WebhookSecretSource}. GitHub Apps share a single
 * app-wide signing secret across all installations, so the scope is
 * {@link Scope#APP_GLOBAL} and the secret is read from
 * {@code hephaestus.integration.github.webhook-secret}. GitHub signs with one secret at a time, so
 * {@code hephaestus.integration.github.webhook-secret-previous} is accepted beside it until the end time of a rotation.
 *
 * <p>Returns an empty list when the secret is unconfigured; the verifier
 * upstream surfaces this as an "invalid: missing-secret" reject rather than crashing,
 * so dev environments without a configured secret degrade gracefully.
 */
@Component
public class GitHubWebhookSecretSource implements WebhookSecretSource {

    private final @Nullable SigningSecrets secrets;

    GitHubWebhookSecretSource(GitHubWebhookProperties properties, WebhookProperties receiver, Clock clock) {
        requireIndependentSigningKeys(properties, receiver);
        String current = properties.webhookSecret();
        this.secrets = current == null || current.isBlank()
                ? null
                : new SigningSecrets(
                        "GITHUB_WEBHOOK_SECRET_PREVIOUS",
                        current,
                        properties.webhookSecretPrevious(),
                        properties.webhookSecretPreviousUntil(),
                        clock);
    }

    /**
     * A signing key signs credentials bound to one connection, so GitHub must never have held it: an administrator of
     * the GitHub App, or of any repository hook with the webhook secret, can read that secret.
     */
    private static void requireIndependentSigningKeys(GitHubWebhookProperties github, WebhookProperties receiver) {
        for (String key : Arrays.asList(receiver.signingKey(), receiver.signingKeyPrevious())) {
            if (key != null && (key.equals(github.webhookSecret()) || key.equals(github.webhookSecretPrevious()))) {
                throw new IllegalStateException("hephaestus.connections.webhook.signing-key and its previous value must"
                        + " differ from hephaestus.integration.github.webhook-secret and its previous value");
            }
        }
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
