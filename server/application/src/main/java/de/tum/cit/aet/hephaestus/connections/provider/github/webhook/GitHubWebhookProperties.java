package de.tum.cit.aet.hephaestus.connections.provider.github.webhook;

import de.tum.cit.aet.hephaestus.platform.security.SecretRules;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The secret that GitHub signs its webhooks with. The other settings below {@code hephaestus.webhook} belong to the
 * receiver, to the routing keys and to the GitLab adapter.
 *
 * @param secret Shared secret that verifies GitHub webhook signatures. The server requires at least
 *     32 printable ASCII characters without spaces, also on an instance without GitHub. Must differ from both routing
 *     secrets.
 * @param previousSecret Previous webhook secret that the receiver still accepts during a rotation. Remove it after the
 *     GitHub App and every GitHub webhook that was created by hand use the current one. At least 32 characters. Requires
 *     the webhook secret, an end time, and a value that differs from it and from both routing secrets.
 * @param previousSecretUntil UTC time, such as 2027-01-31T12:00:00Z, at which the receiver stops to accept the previous
 *     webhook secret. Required with the previous webhook secret, and at most 14 days ahead when the server starts.
 */
@ConfigurationProperties(prefix = "hephaestus.webhook")
public record GitHubWebhookProperties(
        @Nullable String secret,
        @Nullable String previousSecret,
        @Nullable String previousSecretUntil) {
    public GitHubWebhookProperties {
        previousSecret = SecretRules.previous("previousSecret", previousSecret, "secret", secret);
    }

    /** Redacts the secrets so accidental {@code log.info("config: {}", props)} doesn't leak them. */
    @Override
    public String toString() {
        return "GitHubWebhookProperties[secret="
                + (SecretRules.blankToNull(secret) == null ? "<unset>" : "<redacted>")
                + ", previousSecret="
                + (previousSecret == null ? "<unset>" : "<redacted>")
                + ", previousSecretUntil="
                + previousSecretUntil
                + "]";
    }
}
