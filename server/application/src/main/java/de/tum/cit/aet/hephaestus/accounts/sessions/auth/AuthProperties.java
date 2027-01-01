package de.tum.cit.aet.hephaestus.accounts.sessions.auth;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationCredentials;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiSettings;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Authentication configuration. Operator guidance: {@code docs/admin/configuration-readiness.mdx}.
 *
 * @param issuer canonical {@code iss} claim. Its origin is also the public origin of the API and of the webhook
 *     receivers that GitLab and Outline registrations name.
 * @param audience expected {@code aud} claim
 * @param accessTtl access-token lifetime, bounded by the absolute session deadline
 * @param cookieName Name of the access-token cookie. A name that starts with {@code __Host-} requires Secure, Path=/
 *                   and no Domain.
 * @param stateCookieKey Base64-encoded 32-byte AES key that seals the OAuth state and sign-in intent cookies.
 *                       Required outside development.
 * @param loginProviders initial login providers keyed by registration ID; seeding never overwrites
 *                       later administrator edits
 * @param bootstrapAdmins Identities that become instance admins when they sign in, as {@code provider:@username} or
 *                        {@code provider:subject}. Use the subject where a username can be claimed again. Email
 *                        addresses are never matched.
 * @param bootstrapToken Optional token, controlled by the deployment, that recovers an instance without an active
 *                       admin. A blank value turns off the recovery endpoint.
 * @param sessionMaxLifetime absolute session deadline set at login and preserved through refresh
 * @param stepUpMaxAge Maximum age of a sign-in for sensitive actions. A token refresh does not reset the sign-in
 *                     time.
 * @param assuranceEnforced Requires passkey verification and a recent sign-in for protected admin actions. Turn it
 *                          off only on an isolated test instance.
 * @param devLoginEnabled Turns on sign-in without a password for local development. The production profile refuses
 *                        it, and it is unsafe on a deployment that the internet can reach.
 * @param cookieSecure whether auth and CSRF cookies use Secure and the {@code __Host-} prefix;
 *                     disabling is restricted to HTTP E2E tests without the production profile
 * @param browserExtensionIds Chrome extension IDs that may sign in as installed clients. Each ID gets exactly one
 *                            callback and one CORS origin.
 * @param signingKeyNotBefore Makes a new JWT signing key. A server that starts after this instant and finds no signing
 *                            key created at or after it makes one. Older keys keep verifying tokens for access-ttl
 *                            after that, then retire. Set it to the current time, as an ISO-8601 instant, to rotate the key.
 */
@ConfigurationProperties(prefix = "hephaestus.auth")
public record AuthProperties(
        @DefaultValue("http://localhost:8080") URI issuer,
        @DefaultValue("hephaestus-spa") String audience,
        @DefaultValue("24h") Duration accessTtl,
        @DefaultValue(DEFAULT_COOKIE_NAME) String cookieName,
        @DefaultValue("") String stateCookieKey,
        Map<String, LoginProviderSeed> loginProviders,
        @DefaultValue List<String> bootstrapAdmins,
        @DefaultValue("") String bootstrapToken,
        @DefaultValue("7d") Duration sessionMaxLifetime,
        @DefaultValue("5m") Duration stepUpMaxAge,
        @DefaultValue("true") boolean assuranceEnforced,
        @DefaultValue("false") boolean devLoginEnabled,
        @DefaultValue("true") boolean cookieSecure,
        @DefaultValue List<String> browserExtensionIds,
        @Nullable Instant signingKeyNotBefore)
        implements PublicApiSettings, EvaluationCredentials {
    public AuthProperties {
        if (!("http".equals(issuer.getScheme()) || "https".equals(issuer.getScheme()))
                || issuer.getHost() == null
                || issuer.getUserInfo() != null
                || issuer.getQuery() != null
                || issuer.getFragment() != null) {
            throw new IllegalArgumentException(
                    "The auth issuer must be an HTTP(S) URL without credentials, query, or fragment.");
        }
        if (!cookieSecure && !"http".equalsIgnoreCase(issuer.getScheme())) {
            throw new IllegalArgumentException(
                    "hephaestus.auth.cookie-secure must be true unless the issuer uses HTTP.");
        }
        if (!cookieSecure && cookieName.startsWith("__Host-")) {
            throw new IllegalArgumentException("hephaestus.auth.cookie-name must not use __Host- without Secure.");
        }
        loginProviders = loginProviders == null ? Map.of() : loginProviders;
        browserExtensionIds = browserExtensionIds == null
                ? List.of()
                : browserExtensionIds.stream()
                        .map(String::trim)
                        .filter(id -> !id.isEmpty())
                        .toList();
    }

    /**
     * Whether the operator allows a first sign-in through the provider to create an account. Read at every sign-in, not
     * only when the provider is seeded.
     */
    public boolean allowsAccountCreation(LoginProvider provider) {
        var seed = loginProviders.get(provider.getRegistrationId());
        return seed != null && seed.type() == provider.getType() && seed.allowAccountCreation();
    }

    /**
     * Whether a person with no account can sign in through the provider. A provider of a type that links directly
     * (Figma) only signs in a connected account, unless the operator allows it to create one. Readiness counts
     * a provider by this rule.
     */
    public boolean canSignInFirstAccount(LoginProvider provider) {
        var type = provider.getType();
        return type != null && type.signsIn() && (!type.linksDirectly() || allowsAccountCreation(provider));
    }

    @Override
    public boolean hasLoginSecretOtherThan(String placeholder) {
        return loginProviders.values().stream()
                .map(LoginProviderSeed::clientSecret)
                .anyMatch(secret -> !secret.isBlank() && !secret.equals(placeholder));
    }

    /** Public API URLs use the configured API origin, never a request Host or forwarded host. */
    @Override
    public String apiBaseUrl() {
        return UriComponentsBuilder.fromUri(OrganizationContext.publicAddress(issuer))
                .replacePath(ApiPath.PREFIX)
                .replaceQuery(null)
                .fragment(null)
                .build()
                .toUriString();
    }

    public static final String DEFAULT_COOKIE_NAME = "__Host-HEPHAESTUS_AT";

    /** CSRF cookie name: {@code __Host-}-prefixed in production; the prefix is dropped for local http E2E. */
    public static String csrfCookieName(boolean cookieSecure) {
        return cookieSecure ? "__Host-XSRF-TOKEN" : "XSRF-TOKEN";
    }

    /** The CSRF cookie name of this deployment, which the web app echoes in its {@code X-XSRF-TOKEN} header. */
    @Override
    public String csrfCookieName() {
        return csrfCookieName(cookieSecure);
    }

    /**
     * Initial provider settings. GitLab uses {@code baseUrl}; GitHub uses github.com. Scopes are
     * derived by {@code LoginProviderService}, not configurable here, to preserve provider constraints.
     */
    public record LoginProviderSeed(
            LoginProvider.ProviderType type,
            @DefaultValue("") String baseUrl,
            @DefaultValue("") String clientId,
            @DefaultValue("") String clientSecret,
            @DefaultValue("") String displayName,
            @DefaultValue("false") boolean allowAccountCreation) {
        /** Incomplete credentials must not expose a login provider that cannot exchange tokens. */
        public boolean configured() {
            return !isBlank(clientId) && !isBlank(clientSecret);
        }

        public boolean partiallyConfigured() {
            return !configured() && (!isBlank(clientId) || !isBlank(clientSecret));
        }

        /** The blank credential half, for an actionable "set this env var" diagnostic; empty when both are set. */
        public String missingCredentialField() {
            if (isBlank(clientId)) {
                return "client-id";
            }
            if (isBlank(clientSecret)) {
                return "client-secret";
            }
            return "";
        }

        private static boolean isBlank(String value) {
            return value == null || value.isBlank();
        }

        @Override
        public String toString() {
            return "LoginProviderSeed[type=" + type + ", baseUrl=" + baseUrl + ", clientId=" + clientId
                    + ", clientSecret=***, displayName=" + displayName + ", allowAccountCreation="
                    + allowAccountCreation + "]";
        }
    }

    @Override
    public String toString() {
        return "AuthProperties[issuer=" + issuer + ", audience=" + audience + ", stateCookieKey=***, loginProviders="
                + loginProviders + ", bootstrapToken=***, devLoginEnabled=" + devLoginEnabled + ", cookieSecure="
                + cookieSecure + "]";
    }
}
