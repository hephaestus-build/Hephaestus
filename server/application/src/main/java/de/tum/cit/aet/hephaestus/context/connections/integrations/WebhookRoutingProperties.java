package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.platform.security.SecretRules;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Signing keys for the webhooks Hephaestus registers: the connection-scoped GitLab credential and each Outline
 * subscription's signing secret. {@code signingKey} signs new webhooks; {@code signingKeyPrevious} is still accepted
 * while an operator rotates, until every webhook signed with it has been replaced. Without {@code signingKey} neither
 * is registered.
 *
 * @param signingKey Key that signs the webhook token of each GitLab connection and derives the signing secret of each
 *     Outline subscription. At least 32 characters, and must differ from the GitHub webhook secret. GitLab and Outline
 *     webhook registration is skipped when it is unset.
 * @param signingKeyPrevious Previous signing key that the receiver still accepts during a rotation. Keep it until every
 *     webhook signed with it is replaced. Requires the signing key and must differ from it.
 */
@ConfigurationProperties(prefix = "hephaestus.connections.webhook")
public record WebhookRoutingProperties(
        @Nullable String signingKey, @Nullable String signingKeyPrevious) {
    public WebhookRoutingProperties {
        signingKey = SecretRules.blankToNull(signingKey);
        SecretRules.requireLength("signing-key", signingKey);
        signingKeyPrevious =
                SecretRules.previous("signing-key-previous", signingKeyPrevious, "signing-key", signingKey);
    }

    /** Whether {@code value} is a signing key. A secret that a provider holds must not be one. */
    public boolean contains(@Nullable String value) {
        return value != null && (value.equals(signingKey) || value.equals(signingKeyPrevious));
    }

    @Override
    public String toString() {
        return "WebhookRoutingProperties[signingKey=" + (signingKey == null ? "<unset>" : "<redacted>")
                + ", signingKeyPrevious="
                + (signingKeyPrevious == null ? "<unset>" : "<redacted>")
                + "]";
    }
}
