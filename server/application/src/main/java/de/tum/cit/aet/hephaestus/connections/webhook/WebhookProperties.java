package de.tum.cit.aet.hephaestus.connections.webhook;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * What every webhook receiver shares, bound to {@code hephaestus.connections.webhook.*}. The secret that GitHub signs
 * with belongs to the GitHub receiver. See ADR 0008 and ADR 0066.
 *
 * <p>Incoming request size is capped at the {@code WebhookPayloadSizeFilter} before Spring
 * buffers the body — {@code server.tomcat.max-http-post-size} only enforces on form-encoded
 * payloads, so we don't rely on it for JSON webhooks.
 *
 * @param signingKey Key that signs the webhook token of each GitLab connection and derives the signing secret of each
 *     Outline subscription. At least 32 characters, and must differ from the GitHub webhook secret. GitLab and Outline
 *     webhook registration is skipped when it is unset.
 * @param signingKeyPrevious Previous signing key that the receiver still accepts during a rotation. Keep it until every
 *     hook signed with it is replaced. Requires the signing key and must differ from it.
 * @param maxPayloadBytes Largest webhook delivery that the server accepts, in bytes. */
@ConfigurationProperties(prefix = "hephaestus.connections.webhook")
public record WebhookProperties(
        @Nullable String signingKey,
        @Nullable String signingKeyPrevious,
        @DefaultValue("26214400") long maxPayloadBytes) {
    /** Minimum HMAC-SHA256 secret length recommended by NIST SP 800-107. */
    public static final int MIN_SECRET_LENGTH = 32;

    public WebhookProperties {
        signingKey = blankToNull(signingKey);
        requireSecretLength("signing-key", signingKey);
        signingKeyPrevious = previousSecret("signing-key-previous", signingKeyPrevious, "signing-key", signingKey);
        if (maxPayloadBytes < 1) {
            throw new IllegalArgumentException("max-payload-bytes must be >= 1, got: " + maxPayloadBytes);
        }
    }

    /** {@code previous}, or null when it is blank: a blank value must never verify anything. */
    public static @Nullable String previousSecret(
            String name, @Nullable String previous, String currentName, @Nullable String current) {
        String value = blankToNull(previous);
        if (value == null) {
            return null;
        }
        requireSecretLength(name, value);
        if (blankToNull(current) == null) {
            throw new IllegalArgumentException(name + " requires " + currentName);
        }
        if (value.equals(current)) {
            throw new IllegalArgumentException(name + " must differ from " + currentName);
        }
        return value;
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static void requireSecretLength(String name, @Nullable String value) {
        if (value != null && value.length() < MIN_SECRET_LENGTH) {
            throw new IllegalArgumentException(name + " must be at least " + MIN_SECRET_LENGTH + " characters");
        }
    }

    /** Hides the keys, so that a log line with these properties does not leak them. */
    @Override
    public String toString() {
        return "WebhookProperties[signingKey=" + (signingKey == null ? "<unset>" : "<redacted>")
                + ", signingKeyPrevious="
                + (signingKeyPrevious == null ? "<unset>" : "<redacted>")
                + ", maxPayloadBytes="
                + maxPayloadBytes
                + "]";
    }
}
