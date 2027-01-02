package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.platform.security.SecretRules;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The secret that GitHub signs its webhooks with. The keys that Hephaestus signs with are in
 * {@link de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties}.
 *
 * @param webhookSecret Secret that GitHub signs its webhooks with. The server requires at least
 *     32 printable ASCII characters without spaces, also on an instance without GitHub. Must differ from both webhook
 *     signing keys.
 * @param webhookSecretPrevious Previous GitHub webhook secret that the receiver still accepts during a rotation. Remove
 *     it after the GitHub App and every GitHub webhook that was created by hand use the current one. At least 32
 *     characters. Requires the webhook secret, an end time, and a value that differs from it and from both webhook
 *     signing keys.
 * @param webhookSecretPreviousUntil UTC time, such as 2027-01-31T12:00:00Z, at which the receiver stops to accept the
 *     previous GitHub webhook secret. Required with the previous secret, and at most 14 days ahead when the server
 *     starts.
 */
@ConfigurationProperties(prefix = "hephaestus.integration.github")
public record GitHubWebhookProperties(
        @Nullable String webhookSecret,
        @Nullable String webhookSecretPrevious,
        @Nullable String webhookSecretPreviousUntil) {
    public GitHubWebhookProperties {
        webhookSecretPrevious =
                SecretRules.previous("webhook-secret-previous", webhookSecretPrevious, "webhook-secret", webhookSecret);
    }

    /** Redacts the secrets so accidental {@code log.info("config: {}", props)} doesn't leak them. */
    @Override
    public String toString() {
        return "GitHubWebhookProperties[webhookSecret="
                + (SecretRules.blankToNull(webhookSecret) == null ? "<unset>" : "<redacted>")
                + ", webhookSecretPrevious="
                + (webhookSecretPrevious == null ? "<unset>" : "<redacted>")
                + ", webhookSecretPreviousUntil="
                + webhookSecretPreviousUntil
                + "]";
    }
}
