package de.tum.cit.aet.hephaestus.connections.scm.github.webhook;

import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The webhook secret of the GitHub App, bound to {@code hephaestus.integration.github.webhook-secret*}.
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
record GitHubWebhookProperties(
        @Nullable String webhookSecret,
        @Nullable String webhookSecretPrevious,
        @Nullable String webhookSecretPreviousUntil) {
    GitHubWebhookProperties {
        webhookSecretPrevious = WebhookProperties.previousSecret(
                "webhook-secret-previous", webhookSecretPrevious, "webhook-secret", webhookSecret);
    }

    /** Hides the secrets, so that a log line with these properties does not leak them. */
    @Override
    public String toString() {
        return "GitHubWebhookProperties[webhookSecret="
                + (webhookSecret == null || webhookSecret.isBlank() ? "<unset>" : "<redacted>")
                + ", webhookSecretPrevious="
                + (webhookSecretPrevious == null ? "<unset>" : "<redacted>")
                + ", webhookSecretPreviousUntil="
                + webhookSecretPreviousUntil
                + "]";
    }
}
