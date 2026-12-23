package de.tum.cit.aet.hephaestus.connections.provider.github.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.List;
import java.util.Map;

/**
 * Per-kind signing-secret resolution.
 *
 * <p>GitHub uses it with {@link Scope#APP_GLOBAL}: one shared {@code hephaestus.webhook.secret}, and
 * the previous one during a rotation. GitLab and Outline verify a route credential on their connection endpoints
 * instead.
 */
public interface WebhookSecretSource {
    IntegrationKind kind();

    Scope scope();

    /** The secrets that may have signed an incoming webhook. Empty when none is configured. */
    List<byte[]> getSecrets(SecretLookup lookup);

    enum Scope {
        APP_GLOBAL,
    }

    /** Best-effort identification of the request before signature verification: its headers. */
    record SecretLookup(Map<String, String> headers) {
        /** Only the names of the headers: a provider can send its secret in one. */
        @Override
        public String toString() {
            return "SecretLookup[headers=" + headers.keySet() + "]";
        }
    }
}
