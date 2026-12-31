package de.tum.cit.aet.hephaestus.connections.integrations.github.credential;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubApp;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubAppCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.InstallationTokens;
import de.tum.cit.aet.hephaestus.platform.cache.CacheLoads;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExemption;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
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

    // Cache the last answer for each installation to avoid re-minting on every call. A mint calls GitHub, so it runs
    // outside the cache's lock (CacheLoads).
    private final AsyncCache<Long, Answer> installTokens;
    private final Cache<Long, Answer> installTokenCache;

    @Autowired
    public GitHubAppTokenService(GitHubAppCalls app, ConnectionProblemRecorder problems) {
        this(app, problems, Ticker.systemTicker());
    }

    GitHubAppTokenService(GitHubAppCalls app, ConnectionProblemRecorder problems, Ticker ticker) {
        this.app = app;
        this.problems = problems;
        this.installTokens = Caffeine.newBuilder()
                .expireAfter(Expiry.<Long, Answer>writing(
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
            suspended = installation(installationId, timeUntil(end)).suspendedAt() != null;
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
            problems.observeInstallation(installationId, refused);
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
        installTokenCache.invalidate(installationId);
    }

    @Override
    public void dropToken(long installationId, String token) {
        if (installTokenCache.getIfPresent(installationId) instanceof CachedToken stored
                && stored.token().equals(token)) installTokenCache.asMap().remove(installationId, stored);
    }

    private CachedToken resolveToken(long installationId, Instant end) {
        if (installTokenCache.getIfPresent(installationId) instanceof CachedToken cached
                && cached.expiresAt.isAfter(Instant.now().plusSeconds(60))) {
            return cached;
        }

        Answer fresh;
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

        if (fresh instanceof CachedToken ending
                && ending.expiresAt.isBefore(Instant.now().plusSeconds(30))) {
            fresh = fetchTokenWithExpiry(installationId, end);
            installTokenCache.put(installationId, fresh);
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
        return installation(installationId, LONGEST);
    }

    private AppInstallation installation(long installationId, Duration longest) {
        if (!isAppConfigured()) {
            throw new IllegalStateException("GitHub App credentials not configured.");
        }

        try {
            AppInstallation response = app.read(
                            longest, AppInstallation.class, "/app/installations/{installationId}", installationId)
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
     * Asks for this App's installation directly. A deletion can move an installation to an earlier page while the
     * App lists its installations. A deleted account has no installation. For a live account, the login must stay
     * the same across a 404 for the installation.
     *
     * @throws UncheckedIOException if GitHub gives no answer or the account changes during the lookup
     */
    public boolean installedOnAccount(long accountId) {
        if (!isAppConfigured()) {
            throw new IllegalStateException("GitHub App credentials not configured.");
        }
        try {
            return findAccount(accountId).filter(this::installedOn).isPresent();
        } catch (RuntimeException e) {
            throw new UncheckedIOException(new IOException("Could not verify the GitHub account installation", e));
        }
    }

    private boolean installedOn(AccountIdentity account) {
        String route = switch (account.type()) {
            case "Organization" -> "/orgs/{login}/installation";
            case "User" -> "/users/{login}/installation";
            case null, default -> throw new IllegalStateException("Unknown GitHub account type");
        };
        try {
            var installation = app.read(LONGEST, AppInstallation.class, route, account.login())
                    .getBody();
            if (installation == null
                    || installation.id() <= 0
                    || installation.account() == null
                    || installation.account().id() != account.id()) {
                throw new IllegalStateException("GitHub did not identify the installation on this account");
            }
            return true;
        } catch (WebClientResponseException.NotFound absent) {
            // A rename between the two requests also gives a 404 for the old login.
            var current = findAccount(account.id());
            if (current.isPresent() && !account.equals(current.get())) {
                throw new IllegalStateException("GitHub account changed during installation lookup", absent);
            }
            return false;
        }
    }

    private Optional<AccountIdentity> findAccount(long accountId) {
        if (accountId <= 0) throw new IllegalArgumentException("Invalid GitHub account ID");
        try {
            var answer = app.readPublicAccount(LONGEST, AccountIdentity.class, accountId);
            AccountIdentity account = answer.getBody();
            if (answer.getStatusCode().value() != 200
                    || account == null
                    || account.id() != accountId
                    || !account.login().matches("[A-Za-z0-9][A-Za-z0-9_-]*")) {
                throw new IllegalStateException("GitHub did not identify the account");
            }
            return Optional.of(account);
        } catch (WebClientResponseException.NotFound deleted) {
            return Optional.empty();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record AccountIdentity(
            long id, String login, @Nullable String type) {}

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
            forget(installationId);
        }
    }

    // DTOs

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
            @JsonProperty("html_url") @Nullable String htmlUrl) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Account(
                long id,
                @Nullable String login,
                @JsonProperty("avatar_url") @Nullable String avatarUrl) {}
    }
}
