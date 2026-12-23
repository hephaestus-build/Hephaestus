package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.InstallationSuspensionTracker;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubAppCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.InstallationTokens;
import de.tum.cit.aet.hephaestus.platform.cache.CacheLoads;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExemption;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Mints the tokens of the App's installations and keeps each until it ends, and reads or ends an installation.
 *
 * @see <a href="https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-an-installation-access-token-for-a-github-app">GitHub Docs - Installation Access Tokens</a>
 */
@Service
@EgressExempt(EgressExemption.OAUTH_CONTROL_PLANE)
public class GitHubAppTokenService
        implements CapabilityImplementation,
                GitHubInstallationTokens,
                InstallationTokens,
                InstallationSuspensionTracker {

    private static final int INSTALLATIONS_PAGE_SIZE = 100;

    /**
     * For one answer. An uninstall runs while a disconnect holds the connection's lifecycle lock, so no call may wait
     * without bound.
     */
    private static final Duration LONGEST = Duration.ofSeconds(15);

    private final GitHubAppCalls app;

    // Cache installation tokens to avoid re-minting on every call. A mint calls GitHub, so it runs outside the cache's
    // lock (CacheLoads).
    private final AsyncCache<Long, CachedToken> installTokens = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(55))
            .maximumSize(10000)
            .buildAsync();
    private final Cache<Long, CachedToken> installTokenCache = installTokens.synchronous();

    // Track suspended installations to fail fast without calling GitHub.
    // This is an in-memory set that all threads see immediately, bypassing DB transaction isolation.
    private final Set<Long> suspendedInstallations = ConcurrentHashMap.newKeySet();

    public GitHubAppTokenService(GitHubAppCalls app) {
        this.app = app;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Capability capability() {
        return Capability.TOKEN_REFRESH;
    }

    /**
     * Return a valid installation access token for the given installation.
     * Uses the cached token if it exists and has >60s of validity left; otherwise refreshes.
     */
    @Override
    public String installationToken(long installationId) {
        return installationToken(installationId, LONGEST);
    }

    @Override
    public String installationToken(long installationId, Duration atMost) {
        return resolveToken(installationId, Instant.now().plus(atMost)).token();
    }

    /**
     * Mint a fresh installation token via REST API.
     *
     * @throws InstallationNotFoundException if the installation no longer exists (404 from GitHub)
     * @throws InstallationSuspendedException if the installation is suspended
     * @throws ProviderReply.ThrottleException if GitHub limits the App now
     */
    private CachedToken fetchTokenWithExpiry(Long installationId, Instant end) {
        // Fail fast for suspended installations - don't waste API calls
        if (suspendedInstallations.contains(installationId)) {
            throw new InstallationSuspendedException(installationId);
        }

        try {
            Duration left = Duration.between(Instant.now(), end);
            if (!left.isPositive())
                throw new IllegalStateException("No time is left for a token", new TimeoutException());
            var response = app.send(
                            left.compareTo(LONGEST) < 0 ? left : LONGEST,
                            HttpMethod.POST,
                            InstallationTokenResponse.class,
                            "/app/installations/{installationId}/access_tokens",
                            installationId)
                    .getBody();
            if (response == null || response.token() == null) {
                throw new IllegalStateException("Empty token response from GitHub for installation " + installationId);
            }
            return new CachedToken(response.token(), response.expiresAt());
        } catch (ProviderReply.ThrottleException e) {
            // GitHub also limits an App with a 403. A limit says nothing about the installation.
            throw e;
        } catch (WebClientResponseException.NotFound e) {
            // The installation was deleted or is inaccessible. A failed mint is not cached, and resolveToken() evicts
            // the installation's token once this exception reaches it.
            throw new InstallationNotFoundException(installationId, e);
        } catch (WebClientResponseException.Forbidden e) {
            // Any other 403 means suspended - mark it and fail fast
            suspendedInstallations.add(installationId);
            installTokenCache.invalidate(installationId);
            throw new InstallationSuspendedException(installationId, e);
        } catch (RuntimeException e) {
            throw mintFailure(installationId, e);
        }
    }

    /** The cause alone tells whether GitHub was away. An IOException of our own would make a refused key an outage. */
    private static IllegalStateException mintFailure(long installationId, RuntimeException cause) {
        return new IllegalStateException("GitHub error minting installation token for " + installationId, cause);
    }

    /**
     * Mark an installation as suspended. Token minting will fail fast for suspended installations.
     * Call this when receiving a suspend event to immediately block all threads from hitting GitHub.
     */
    public void markInstallationSuspended(long installationId) {
        suspendedInstallations.add(installationId);
        installTokenCache.invalidate(installationId); // Also evict any cached token
    }

    /**
     * Mark an installation as active (not suspended). Token minting will proceed normally.
     * Call this when receiving an unsuspend event or when installation is created.
     */
    public void markInstallationActive(long installationId) {
        suspendedInstallations.remove(installationId);
    }

    /**
     * Check if an installation is marked as suspended in memory.
     */
    @Override
    public boolean isInstallationMarkedSuspended(long installationId) {
        return suspendedInstallations.contains(installationId);
    }

    @Override
    public void dropToken(long installationId, String token) {
        installTokenCache
                .asMap()
                .computeIfPresent(installationId, (id, stored) -> stored.token().equals(token) ? null : stored);
    }

    private CachedToken resolveToken(long installationId, Instant end) {
        CachedToken cached = installTokenCache.getIfPresent(installationId);
        if (cached != null && cached.expiresAt.isAfter(Instant.now().plusSeconds(60))) {
            return cached;
        }

        CachedToken fresh;
        try {
            fresh = CacheLoads.get(installTokens, installationId, id -> fetchTokenWithExpiry(id, end), end);
        } catch (InstallationNotFoundException e) {
            // The installation is gone: no token of it stays cached.
            installTokenCache.invalidate(installationId);
            throw e;
        }

        if (fresh == null) {
            throw new IllegalStateException("Failed to mint installation token for " + installationId);
        }

        if (fresh.expiresAt.isBefore(Instant.now().plusSeconds(30))) {
            fresh = fetchTokenWithExpiry(installationId, end);
            installTokenCache.put(installationId, fresh);
        }

        return fresh;
    }

    @Override
    public boolean isAppConfigured() {
        return app.isConfigured();
    }

    @Override
    public long appId() {
        return app.appId();
    }

    // Installation Status Verification

    /**
     * Verify the current status of an installation via GitHub REST API.
     * Uses App JWT authentication (not installation token) so it works even for suspended installations.
     *
     * @param installationId the installation to check
     * @return true if the installation is currently suspended, false if active
     * @throws InstallationNotFoundException if the installation no longer exists
     */
    public boolean isInstallationSuspended(long installationId) {
        return installation(installationId).suspendedAt() != null;
    }

    /**
     * Reads an installation of this App with the App JWT: the account it is installed on and whether it is
     * suspended. The installation id that a person brings is only a claim; this read is what GitHub says about it.
     *
     * @throws InstallationNotFoundException if the installation no longer exists
     */
    public AppInstallation installation(long installationId) {
        if (!isAppConfigured()) {
            throw new IllegalStateException("GitHub App credentials not configured.");
        }

        try {
            AppInstallation response = app.read(
                            LONGEST, AppInstallation.class, "/app/installations/{installationId}", installationId)
                    .getBody();

            if (response == null) {
                throw new IllegalStateException("Empty response from GitHub for installation " + installationId);
            }

            return response;
        } catch (WebClientResponseException.NotFound e) {
            throw new InstallationNotFoundException(installationId, e);
        } catch (WebClientResponseException e) {
            // Other HTTP errors (403 Forbidden, 500 Internal Server Error, etc.)
            throw new UncheckedIOException(new IOException(
                    "GitHub API error checking installation status for " + installationId + ": " + e.getStatusCode(),
                    e));
        } catch (RuntimeException e) {
            // Network errors, timeouts, or other transient issues
            throw new UncheckedIOException(
                    new IOException("GitHub error checking installation status for " + installationId, e));
        }
    }

    /**
     * Whether this App has an installation on the GitHub account with this id, read with the App JWT. The account id
     * stays when an organization or a person changes the login.
     *
     * @throws UncheckedIOException if GitHub gives no answer
     */
    public boolean installedOnAccount(long accountId) {
        if (!isAppConfigured()) {
            throw new IllegalStateException("GitHub App credentials not configured.");
        }
        try {
            for (int page = 1; ; page++) {
                AppInstallation[] installations = Objects.requireNonNull(app.read(
                                LONGEST,
                                AppInstallation[].class,
                                "/app/installations?per_page={size}&page={page}",
                                INSTALLATIONS_PAGE_SIZE,
                                page)
                        .getBody());
                for (AppInstallation installation : installations) {
                    AppInstallation.Account account = installation.account();
                    if (account != null && account.id() == accountId) return true;
                }
                if (installations.length < INSTALLATIONS_PAGE_SIZE) return false;
            }
        } catch (WebClientResponseException e) {
            throw new UncheckedIOException(
                    new IOException("GitHub API error listing the installations of this App: " + e.getStatusCode(), e));
        } catch (RuntimeException e) {
            throw new UncheckedIOException(new IOException("GitHub error listing the installations of this App", e));
        }
    }

    /** Deletes an installation with the App JWT. A missing installation is already deleted. */
    public void deleteInstallation(long installationId) {
        if (!isAppConfigured()) {
            throw new IllegalStateException("GitHub App credentials not configured.");
        }
        try {
            app.send(LONGEST, HttpMethod.DELETE, Void.class, "/app/installations/{installationId}", installationId);
        } catch (WebClientResponseException.NotFound e) {
            // Desired state already reached.
        } catch (WebClientResponseException e) {
            throw new UncheckedIOException(new IOException(
                    "GitHub API error deleting installation " + installationId + ": " + e.getStatusCode(), e));
        } catch (RuntimeException e) {
            throw new UncheckedIOException(new IOException("GitHub error deleting installation " + installationId, e));
        } finally {
            installTokenCache.invalidate(installationId);
            suspendedInstallations.remove(installationId);
        }
    }

    // DTOs

    private record CachedToken(String token, Instant expiresAt) {
        @Override
        public String toString() {
            return "CachedToken[token=***, expiresAt=" + expiresAt + "]";
        }
    }

    private record InstallationTokenResponse(
            String token, @JsonProperty("expires_at") Instant expiresAt) {
        @Override
        public String toString() {
            return "InstallationTokenResponse[token=***, expiresAt=" + expiresAt + "]";
        }
    }

    /**
     * One installation of this App. {@code targetType} is {@code Organization} or {@code User}; an enterprise
     * installation's account has no login.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AppInstallation(
            long id,
            @JsonProperty("target_type") @Nullable String targetType,
            @Nullable Account account,
            @JsonProperty("repository_selection") @Nullable String repositorySelection,
            @JsonProperty("suspended_at") @Nullable Instant suspendedAt) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Account(
                long id,
                @Nullable String login,
                @JsonProperty("avatar_url") @Nullable String avatarUrl) {}
    }
}
