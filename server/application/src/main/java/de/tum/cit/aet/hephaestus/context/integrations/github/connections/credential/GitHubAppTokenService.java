package de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EgressExempt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EgressExemption;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubAppCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.InstallationTokens;
import de.tum.cit.aet.hephaestus.platform.web.cache.CacheLoads;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Mints the tokens of the App's installations and keeps each until it ends, and reads or ends an installation.
 *
 * @see <a href="https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-an-installation-access-token-for-a-github-app">GitHub Docs - Installation Access Tokens</a>
 */
@Service
@Slf4j
@EgressExempt(EgressExemption.OAUTH_CONTROL_PLANE)
public class GitHubAppTokenService implements GitHubApp, InstallationTokens {

    /**
     * For one answer. An uninstall runs while a disconnect holds the connection's lifecycle lock, so no call may wait
     * without bound.
     */
    private static final Duration LONGEST = Duration.ofSeconds(15);

    private static final Duration TOKEN_HOLDS = Duration.ofMinutes(55);

    /**
     * Callers repeat by themselves, and GitHub gives a refused installation no token. No event tells about the end of a
     * refusal, and only one server gets the event for the end of a suspension, so each asks again after this time.
     */
    private static final Duration REFUSAL_HOLDS = Duration.ofMinutes(1);

    private final GitHubAppCalls app;
    private final ConnectionProblemRecorder problems;

    private record InstallationKey(long appId, long installationId) {}

    // Cache the last answer for each installation to avoid re-minting on every call. A mint calls GitHub, so it runs
    // outside the cache's lock (CacheLoads).
    private final AsyncCache<InstallationKey, Answer> installTokens;
    private final Cache<InstallationKey, Answer> installTokenCache;

    @Autowired
    public GitHubAppTokenService(GitHubAppCalls app, ConnectionProblemRecorder problems) {
        this(app, problems, Ticker.systemTicker());
    }

    GitHubAppTokenService(GitHubAppCalls app, ConnectionProblemRecorder problems, Ticker ticker) {
        this.app = app;
        this.problems = problems;
        this.installTokens = Caffeine.newBuilder()
                .expireAfter(Expiry.<InstallationKey, Answer>writing(
                        (_, answer) -> answer instanceof Refusal ? REFUSAL_HOLDS : TOKEN_HOLDS))
                .maximumSize(10000)
                .ticker(ticker)
                .buildAsync();
        this.installTokenCache = installTokens.synchronous();
    }

    /**
     * Return a valid installation access token for the given installation.
     * Uses the cached token if it exists and has >60s of validity left; otherwise refreshes.
     */
    public String installationToken(long installationId) {
        return installationToken(installationId, LONGEST);
    }

    @Override
    public String installationToken(long installationId, Duration atMost) {
        return resolveToken(installationId, Instant.now().plus(atMost)).token();
    }

    /**
     * Mint a fresh installation token via REST API. The answer is a refusal if GitHub refuses the installation for good.
     *
     * @throws InstallationNotFoundException if the installation no longer exists (404 from GitHub)
     * @throws ProviderReply.ThrottleException if GitHub limits the App now
     */
    private Answer fetchTokenWithExpiry(Long installationId, Instant end) {
        try {
            var response = app.send(
                            timeUntil(end),
                            HttpMethod.POST,
                            InstallationTokenResponse.class,
                            "/app/installations/{installationId}/access_tokens",
                            installationId)
                    .getBody();
            if (response == null || response.token() == null) {
                throw new IllegalStateException("Empty token response from GitHub for installation " + installationId);
            }
            observe(installationId, false);
            return new CachedToken(response.token(), response.expiresAt());
        } catch (ProviderReply.ThrottleException e) {
            // GitHub also limits an App with a 403. A limit says nothing about the installation.
            throw e;
        } catch (WebClientResponseException.NotFound e) {
            // The installation was deleted or is inaccessible. A failed mint is not cached, and resolveToken() evicts
            // the installation's token once this exception reaches it.
            throw new InstallationNotFoundException(installationId, e);
        } catch (WebClientResponseException.Forbidden e) {
            return refusal(installationId, e, end);
        } catch (RuntimeException e) {
            throw mintFailure(installationId, e);
        }
    }

    /**
     * GitHub sends the same 403 for a suspension and for any other reason, so the installation itself says which one it
     * is. A read that fails for a limit or an outage leaves the reason open, and nothing is kept.
     */
    private Refusal refusal(long installationId, WebClientResponseException.Forbidden refused, Instant end) {
        boolean suspended;
        try {
            suspended = installation(AppInstallation.class, installationId, timeUntil(end))
                            .suspendedAt()
                    != null;
        } catch (UncheckedIOException e) {
            // GitHub refuses the App itself. That is no suspension of the installation.
            if (!(ProviderReply.refusalOf(e) instanceof WebClientResponseException.Forbidden)
                    || ProviderReply.causeOf(e, ProviderReply.ThrottleException.class) != null) throw e;
            suspended = false;
        }
        if (!suspended) {
            log.warn(
                    "GitHub refuses a token, and the installation is not suspended: installationId={}, requestId={}",
                    installationId,
                    refused.getHeaders().getFirst("X-GitHub-Request-Id"));
        }
        // A suspension takes the place of an earlier refusal without a name.
        observe(installationId, !suspended);
        return new Refusal(refused, suspended);
    }

    /** The caller must see GitHub's answer, not that this server could not write it down. */
    private void observe(long installationId, boolean refused) {
        try {
            problems.observeInstallation(appId(), installationId, refused);
        } catch (RuntimeException e) {
            log.warn("Could not record what GitHub answered: installationId={}", installationId, e);
        }
    }

    private static Duration timeUntil(Instant end) {
        Duration left = Duration.between(Instant.now(), end);
        if (!left.isPositive()) throw new IllegalStateException("No time is left for a token", new TimeoutException());
        return left.compareTo(LONGEST) < 0 ? left : LONGEST;
    }

    /** The cause alone tells whether GitHub was away. An IOException of our own would make a refused key an outage. */
    private static IllegalStateException mintFailure(long installationId, RuntimeException cause) {
        return new IllegalStateException("GitHub error minting installation token for " + installationId, cause);
    }

    /** GitHub suspended the installation or ended that, so its last answer no longer holds. The next call asks again. */
    public void forget(long installationId) {
        installTokenCache.invalidate(new InstallationKey(appId(), installationId));
    }

    @Override
    public void dropToken(long installationId, String token) {
        var key = new InstallationKey(appId(), installationId);
        if (installTokenCache.getIfPresent(key) instanceof CachedToken stored
                && stored.token().equals(token)) installTokenCache.asMap().remove(key, stored);
    }

    private CachedToken resolveToken(long installationId, Instant end) {
        var key = new InstallationKey(appId(), installationId);
        if (installTokenCache.getIfPresent(key) instanceof CachedToken cached
                && cached.expiresAt.isAfter(Instant.now().plusSeconds(60))) {
            return cached;
        }

        Answer fresh;
        try {
            fresh = CacheLoads.get(installTokens, key, id -> fetchTokenWithExpiry(id.installationId(), end), end);
        } catch (InstallationNotFoundException e) {
            // The installation is gone: no token of it stays cached.
            installTokenCache.invalidate(new InstallationKey(appId(), installationId));
            throw e;
        }

        if (fresh == null) {
            throw new IllegalStateException("Failed to mint installation token for " + installationId);
        }

        if (fresh instanceof CachedToken ending
                && ending.expiresAt.isBefore(Instant.now().plusSeconds(30))) {
            fresh = fetchTokenWithExpiry(installationId, end);
            installTokenCache.put(key, fresh);
        }

        return switch (fresh) {
            case CachedToken token -> token;
            case Refusal refusal ->
                throw refusal.suspended()
                        ? new InstallationSuspendedException(installationId, refusal.cause())
                        : new InstallationRefusedException(installationId, refusal.cause());
        };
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
        return installation(AppInstallation.class, installationId, LONGEST);
    }

    /**
     * What the installation grants to this App, as {@link #installation(long)} reads it.
     *
     * @throws InstallationNotFoundException if the installation no longer exists
     */
    public InstallationGrants grants(long installationId) {
        return installation(InstallationGrants.class, installationId, LONGEST);
    }

    @Override
    public Permissions permissions(long installationId) {
        var current = installation(installationId);
        if (current.id() != installationId || current.suspendedAt() != null) {
            throw new IllegalStateException("GitHub did not confirm the active installation");
        }
        boolean organization = "Organization".equals(current.targetType());
        return new Permissions(
                current.canRead("discussions"), organization && current.canRead("organization_projects"), organization);
    }

    private <T> T installation(Class<T> as, long installationId, Duration longest) {
        if (!isAppConfigured()) {
            throw new IllegalStateException("GitHub App credentials not configured.");
        }

        try {
            T response = app.read(longest, as, "/app/installations/{installationId}", installationId)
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

    /** What GitHub answered to the last request for a token of an installation. */
    private sealed interface Answer {}

    private record Refusal(WebClientResponseException cause, boolean suspended) implements Answer {}

    private record CachedToken(String token, Instant expiresAt) implements Answer {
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

    /** @param permissions each permission with its level, such as {@code issues} and {@code write} */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InstallationGrants(
            @JsonProperty("suspended_at") @Nullable Instant suspendedAt,
            @Nullable Map<String, String> permissions) {}

    /**
     * One installation of this App. {@code targetType} is {@code Organization} or {@code User}; an enterprise
     * installation's account has no login.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AppInstallation(
            long id,
            @JsonProperty("target_type") @Nullable String targetType,
            @Nullable Account account,
            @JsonProperty("suspended_at") @Nullable Instant suspendedAt,
            @JsonProperty("html_url") @Nullable String htmlUrl,
            @Nullable Map<String, String> permissions) {

        boolean canRead(String permission) {
            return switch (permissions == null ? null : permissions.get(permission)) {
                case "read", "write", "admin" -> true;
                case null, default -> false;
            };
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Account(
                long id,
                @Nullable String login,
                @JsonProperty("avatar_url") @Nullable String avatarUrl) {}
    }
}
