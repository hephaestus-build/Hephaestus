package de.tum.cit.aet.hephaestus.accounts.sessions.config;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthMetrics;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.AccessTokenAdmission;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.CookieBearerTokenResolver;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.JwtSigningKeyService;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.RevocationAwareJwtDecoder;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.StaleAuthCookieFilter;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;

/** Wires issuance and verification for ES256 cookie-session JWTs (ADR 0017). */
@ConditionalOnServerRole
@Configuration
@EnableConfigurationProperties(AuthProperties.class)
public class AuthJwtConfig {

    private static final Logger log = LoggerFactory.getLogger(AuthJwtConfig.class);

    private final JwtSigningKeyService keyService;

    public AuthJwtConfig(JwtSigningKeyService keyService) {
        this.keyService = keyService;
    }

    @Bean
    public RevocationAwareJwtDecoder hephaestusJwtDecoder(
            AccessTokenAdmission admission,
            AuthEventLogger authEventLogger,
            AuthProperties properties,
            CacheManager cacheManager,
            Clock clock,
            AuthMetrics authMetrics) {
        return new RevocationAwareJwtDecoder(
                keyService, admission, authEventLogger, properties, cacheManager, clock, authMetrics);
    }

    /**
     * Cookie-first bearer-token resolver (concrete type). Exposed as a bean so it is injectable both
     * as the resource-server {@link BearerTokenResolver} (below) and directly by
     * {@code AuthBeginController}, which validates the access cookie for link-mode account binding.
     */
    @Bean
    public CookieBearerTokenResolver cookieBearerTokenResolver(AuthProperties properties) {
        return new CookieBearerTokenResolver(properties);
    }

    /**
     * Evicts a stale access cookie before the bearer filter so it can't 401 a public endpoint (the
     * login page's {@code GET /identity-providers}). Uses the LOCAL signature/exp decoder — no DB hit —
     * so the authenticated hot path is unaffected. Registered on the app chain by {@code SecurityConfig}.
     */
    @Bean
    public StaleAuthCookieFilter staleAuthCookieFilter(AuthProperties properties) {
        return new StaleAuthCookieFilter(
                properties.cookieName(), RevocationAwareJwtDecoder.localSignatureDecoder(keyService, properties));
    }

    /**
     * Resource-server bearer-token resolution from the SPA's access-token cookie, with a header
     * fallback (ADR 0017). Built in the auth module so the root {@code SecurityConfig} depends only on
     * the framework {@link BearerTokenResolver} interface, not the non-exposed {@code core} internals.
     */
    @Bean
    @Primary
    public BearerTokenResolver hephaestusBearerTokenResolver(CookieBearerTokenResolver cookieBearerTokenResolver) {
        return cookieBearerTokenResolver;
    }

    // Build profiles load the authentication contract but have no database to seed.
    @Bean
    @Profile("!specs & !cds-training")
    ApplicationRunner seedKeysOnStartup(StoredSystemSecrets storedSecrets) {
        return args -> {
            // First, and not caught: a server whose system key does not open the stored keys would otherwise start,
            // report ready and refuse every session. Before the bootstrap, so such a server never seals a new signing
            // key that the servers with the right key cannot open. A new database has nothing to check.
            keyService.verifyActiveKeysOpen();
            storedSecrets.verifyAllOpen();
            try {
                keyService.ensureActiveKey();
            } catch (RuntimeException e) {
                log.warn("auth.jwt: deferred signing-key bootstrap (will seed on first issuance): {}", e.toString());
            }
        };
    }
}
