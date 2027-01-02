package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.platform.security.SigningSecrets;
import java.time.Clock;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The secrets that may have signed a GitHub delivery. A GitHub App has one signing secret for all its installations,
 * {@code hephaestus.integration.github.webhook-secret}. GitHub signs with one secret at a time, so
 * {@code hephaestus.integration.github.webhook-secret-previous} is accepted beside it until the end time of a rotation.
 *
 * <p>Returns an empty list when the secret is unconfigured; the verifier
 * upstream surfaces this as an "invalid: missing-secret" reject rather than crashing,
 * so dev environments without a configured secret degrade gracefully.
 */
@Component
public class GitHubWebhookSecretSource {

    private final @Nullable SigningSecrets secrets;

    /**
     * A signing key signs credentials bound to one connection, so it must not be a secret of GitHub: an administrator
     * of the GitHub App or of any repository webhook that holds such a secret can read it.
     */
    public GitHubWebhookSecretSource(
            GitHubWebhookProperties properties, WebhookRoutingProperties routing, Clock clock) {
        String current = properties.webhookSecret();
        if (routing.contains(current) || routing.contains(properties.webhookSecretPrevious())) {
            throw new IllegalStateException(
                    "hephaestus.connections.webhook.signing-key and its previous value must differ from"
                            + " hephaestus.integration.github.webhook-secret and its previous value");
        }
        this.secrets = current == null || current.isBlank()
                ? null
                : new SigningSecrets(
                        "GITHUB_WEBHOOK_SECRET_PREVIOUS",
                        current,
                        properties.webhookSecretPrevious(),
                        properties.webhookSecretPreviousUntil(),
                        clock);
    }

    public List<byte[]> getSecrets() {
        return secrets == null ? List.of() : secrets.accepted();
    }
}
