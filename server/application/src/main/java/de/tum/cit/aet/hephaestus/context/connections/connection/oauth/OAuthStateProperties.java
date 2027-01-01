package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Typed binding for {@code hephaestus.connections.oauth-state.*} — the HMAC + single-use settings
 * for OAuth {@code state} tokens.
 *
 * <p>Sibling of {@code hephaestus.connections.oauth} (callback redirects, bound by
 * {@code OAuthCallbackProperties}); kept separate so the security-sensitive HMAC key has its
 * own namespace.
 *
 * <p>{@code key} is nullable here: production refuses to start without it, and outside production
 * {@link HmacOAuthStateService} generates a temporary key.
 *
 * @param key Key that signs OAuth state tokens. Required in production; outside production a temporary key is
 *     generated.
 * @param ttl freshness window for issued state tokens (default 10 minutes)
 * @param nonceRetention how long consumed/expired nonce rows are kept before the daily sweep
 *     prunes them (default 7 days)
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.connections.oauth-state")
public record OAuthStateProperties(
        @Nullable String key,
        @DefaultValue("PT10M") Duration ttl,
        @DefaultValue("P7D") Duration nonceRetention) {
    public OAuthStateProperties {
        if (ttl == null) {
            ttl = Duration.ofMinutes(10);
        }
        if (nonceRetention == null) {
            nonceRetention = Duration.ofDays(7);
        }
    }

    @Override
    public String toString() {
        return "OAuthStateProperties[key=***, ttl=" + ttl + ", nonceRetention=" + nonceRetention + "]";
    }
}
