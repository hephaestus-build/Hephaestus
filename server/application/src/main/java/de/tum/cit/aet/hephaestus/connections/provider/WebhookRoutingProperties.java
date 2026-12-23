package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.platform.security.SecretRules;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Routing keys for the webhooks Hephaestus registers: the connection-scoped GitLab credential and each Outline
 * subscription's signing secret. {@code secret} signs new webhooks; {@code previousSecret} is still accepted while an
 * operator rotates, until every webhook signed with it has been replaced. Without {@code secret} neither is registered.
 *
 * @param secret Key that signs the webhook token of each GitLab connection and derives the signing secret of each
 *     Outline subscription. At least 32 characters, and must differ from the webhook secret. GitLab and Outline
 *     webhook registration is skipped when it is unset.
 * @param previousSecret Previous routing key that the receiver still accepts during a rotation. Keep it until every
 *     webhook signed with it is replaced. Requires routing.secret and must differ from it.
 */
@ConfigurationProperties(prefix = "hephaestus.webhook.routing")
public record WebhookRoutingProperties(
        @Nullable String secret, @Nullable String previousSecret) {
    public WebhookRoutingProperties {
        secret = SecretRules.blankToNull(secret);
        SecretRules.requireLength("routing.secret", secret);
        previousSecret = SecretRules.previous("routing.previousSecret", previousSecret, "routing.secret", secret);
    }

    /** Whether {@code value} is a routing key. A secret that a provider holds must not be one. */
    public boolean contains(@Nullable String value) {
        return value != null && (value.equals(secret) || value.equals(previousSecret));
    }

    @Override
    public String toString() {
        return "WebhookRoutingProperties[secret=" + (secret == null ? "<unset>" : "<redacted>")
                + ", previousSecret="
                + (previousSecret == null ? "<unset>" : "<redacted>")
                + "]";
    }
}
