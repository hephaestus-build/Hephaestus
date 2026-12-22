package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ActiveScmCredentials;
import de.tum.cit.aet.hephaestus.connections.spi.InstallationTokenProvider;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Manages GitLab Personal Access Token retrieval and validation.
 *
 * <p>This service encapsulates all GitLab-specific token logic:
 * <ul>
 *   <li>PAT retrieval from workspace via {@link InstallationTokenProvider}</li>
 *   <li>Token validation against {@code /api/v4/user} endpoint</li>
 *   <li>Server URL resolution (custom for self-hosted, default for gitlab.com)</li>
 *   <li>Validation result caching via Caffeine</li>
 * </ul>
 *
 * <p>Unlike {@link de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService}
 * which mints short-lived installation tokens from JWTs, this service works with
 * long-lived PATs that only need periodic validation.
 *
 * @see <a href="https://docs.gitlab.com/ee/api/rest/#personalprojectgroup-access-tokens">GitLab API Authentication</a>
 */
@Service
@Slf4j
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabTokenService {

    private static final String USER_ENDPOINT = "/api/v4/user";

    private final InstallationTokenProvider tokenProvider;
    private final ActiveScmCredentials credentials;
    private final WebClient validationWebClient;
    private final GitLabProperties properties;
    private final Cache<Long, ValidatedToken> validationCache;

    public GitLabTokenService(
            InstallationTokenProvider tokenProvider,
            ActiveScmCredentials credentials,
            GitLabWebClients webClientBuilder,
            GitLabProperties properties) {
        this.tokenProvider = tokenProvider;
        this.credentials = credentials;
        this.validationWebClient = webClientBuilder.builder().build();
        this.properties = properties;
        this.validationCache = Caffeine.newBuilder()
                .expireAfterWrite(properties.tokenValidationCacheDuration())
                .maximumSize(1000)
                .build();
    }

    /**
     * The server and the Personal Access Token of a scope's GitLab connection, from one read of it, so the token goes
     * only to the server it was stored with.
     *
     * @throws IllegalStateException if the scope has no active GitLab connection or no token
     */
    public ServerAccess access(long scopeId) {
        var source = credentials
                .withToken(scopeId)
                .filter(active -> active.kind() == IntegrationKind.GITLAB)
                .orElseThrow(() -> new IllegalStateException("Scope " + scopeId + " has no active GitLab connection."));
        var bearer = source.bearer();
        if (bearer == null || bearer.token().isBlank()) {
            throw new IllegalStateException("The GitLab connection of scope " + scopeId + " has no stored token.");
        }
        String stored = source.connection().serverUrl();
        return new ServerAccess(
                stored == null || stored.isBlank() ? properties.defaultServerUrl() : serverUrlOf(stored),
                bearer.token());
    }

    /**
     * Gets the Personal Access Token for a scope.
     *
     * @param scopeId the workspace/scope ID
     * @return the PAT
     * @throws IllegalStateException if scope is not active or has no token
     */
    public String getAccessToken(Long scopeId) {
        var access = tokenProvider.access(scopeId, IntegrationKind.GITLAB);
        if (!access.active()) {
            throw new IllegalStateException(
                    "Scope " + scopeId + " is not active (suspended or purged). Refusing to provide token.");
        }

        String token = access.personalAccessToken();
        if (token == null || token.isBlank()) {
            throw new IllegalStateException(
                    "Scope " + scopeId + " is configured for GitLab PAT access but no token is stored.");
        }
        return token;
    }

    /**
     * Resolves the GitLab server URL for a scope.
     * <p>
     * Returns the server URL of the workspace's connection. A workspace with no connection gets
     * the configured default.
     *
     * @param scopeId the workspace/scope ID
     * @return the server URL (never null, never blank)
     */
    public String resolveServerUrl(Long scopeId) {
        String configured =
                tokenProvider.connection(scopeId, IntegrationKind.GITLAB).serverUrl();
        return configured == null ? properties.defaultServerUrl() : serverUrlOf(configured);
    }

    /** The server URL that a connection stores, as the API clients address it. */
    public String serverUrlOf(String configured) {
        return stripTrailingSlash(configured);
    }

    /**
     * Validates the PAT for a scope against the GitLab REST API.
     * <p>
     * Makes a {@code GET /api/v4/user} call with the token to verify it is valid.
     * Results are cached for the configured duration to avoid excessive validation calls.
     *
     * @param scopeId the workspace/scope ID
     * @return the validated token info, or null if validation fails
     */
    @Nullable
    public ValidatedToken validateToken(Long scopeId) {
        ValidatedToken cached = validationCache.getIfPresent(scopeId);
        if (cached != null) {
            return cached;
        }

        String token;
        try {
            token = getAccessToken(scopeId);
        } catch (IllegalStateException e) {
            log.warn(
                    "Cannot validate token for scope {}: {}",
                    scopeId,
                    e.getClass().getSimpleName());
            return null;
        }

        String serverUrl = resolveServerUrl(scopeId);

        try {
            GitLabUserResponse user = validationWebClient
                    .get()
                    .uri(serverUrl + USER_ENDPOINT)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .attribute(GitLabGraphQlClientProvider.SCOPE_ID_ATTRIBUTE, scopeId)
                    .retrieve()
                    .bodyToMono(GitLabUserResponse.class)
                    .block(Duration.ofSeconds(10));

            if (user != null) {
                ValidatedToken validated = new ValidatedToken(token, user.id(), user.username(), Instant.now());
                validationCache.put(scopeId, validated);
                log.info("GitLab token validated: scopeId={}, userId={}", scopeId, user.id());
                return validated;
            }
        } catch (WebClientResponseException e) {
            HttpStatusCode status = e.getStatusCode();
            if (status.value() == 401 || status.value() == 403) {
                log.warn("GitLab token invalid for scope {}: status={}", scopeId, status.value());
            } else {
                // The status classifies the failure; the response message carries the request URI.
                log.error("GitLab token validation failed for scope {}: status={}", scopeId, status.value());
            }
        } catch (Exception e) {
            log.error(
                    "GitLab token validation error for scope {}: {}",
                    scopeId,
                    e.getClass().getSimpleName());
        }

        return null;
    }

    /**
     * Checks if the token for a scope is valid (uses cache).
     */
    public boolean isTokenValid(Long scopeId) {
        return validateToken(scopeId) != null;
    }

    /**
     * Invalidates cached validation for a scope.
     * Call when a token is known to be rotated or revoked.
     */
    public void invalidateCache(Long scopeId) {
        validationCache.invalidate(scopeId);
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /** A server URL as the API clients address it, and the token that belongs to it. */
    public record ServerAccess(String serverUrl, String token) {
        /** Excludes the token value to prevent accidental credential exposure in logs. */
        @Override
        public String toString() {
            return "ServerAccess[serverUrl=" + serverUrl + "]";
        }
    }

    /**
     * Validated token information cached after successful {@code /api/v4/user} call.
     *
     * @param token       the personal access token
     * @param gitlabUserId the GitLab user ID (numeric)
     * @param username     the GitLab username
     * @param validatedAt  when the token was last validated
     */
    public record ValidatedToken(String token, long gitlabUserId, String username, Instant validatedAt) {
        /** Excludes the token value to prevent accidental credential exposure in logs. */
        @Override
        public String toString() {
            return ("ValidatedToken[gitlabUserId=" + gitlabUserId
                    + ", username="
                    + username
                    + ", validatedAt="
                    + validatedAt
                    + "]");
        }
    }

    /**
     * Minimal response from GitLab {@code GET /api/v4/user} endpoint.
     * Only includes fields needed for token validation.
     */
    record GitLabUserResponse(long id, String username) {}
}
