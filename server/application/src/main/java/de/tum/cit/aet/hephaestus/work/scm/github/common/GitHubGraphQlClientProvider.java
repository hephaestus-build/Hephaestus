package de.tum.cit.aet.hephaestus.work.scm.github.common;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlThrottle;
import de.tum.cit.aet.hephaestus.work.scm.github.credentials.GitHubCredentialRefusalFilter;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHRateLimit;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;

/** Creates authenticated GitHub GraphQL clients. Only {@link #forWrites} gives one that may send a mutation. */
@Component
public class GitHubGraphQlClientProvider {

    private final HttpGraphQlClient baseClient;
    private final SourceCredentials credentials;
    private final GitHubInstallationTokens installationTokens;
    private final RateLimitTracker rateLimitTracker;
    private final GitHubRestRateLimitSeeder rateLimitSeeder;
    private final ProviderGraphQlClientFactory clientFactory;

    public GitHubGraphQlClientProvider(
            HttpGraphQlClient gitHubGraphQlClient,
            SourceCredentials credentials,
            GitHubInstallationTokens installationTokens,
            RateLimitTracker rateLimitTracker,
            GitHubRestRateLimitSeeder rateLimitSeeder,
            ProviderGraphQlClientFactory clientFactory) {
        this.baseClient = gitHubGraphQlClient;
        this.credentials = credentials;
        this.installationTokens = installationTokens;
        this.rateLimitTracker = rateLimitTracker;
        this.rateLimitSeeder = rateLimitSeeder;
        this.clientFactory = clientFactory;
    }

    /**
     * Returns an authenticated HttpGraphQlClient for the given scope.
     * <p>
     * The client is created by cloning the base client and adding the appropriate
     * authentication header based on the scope's git provider mode:
     * <ul>
     * <li>GitHub App Installation: Uses short-lived installation tokens</li>
     * <li>Personal Access Token: Uses the stored PAT</li>
     * </ul>
     *
     * @param scopeId the scope ID to authenticate for
     * @return authenticated HttpGraphQlClient ready for use
     * @throws IllegalArgumentException if scope not found
     * @throws IllegalStateException    if scope has invalid authentication
     *                                  config
     */
    public HttpGraphQlClient forScope(Long scopeId) {
        var access = access(scopeId);
        String token = tokenOf(access);
        // Learn this scope's real GraphQL ceiling from REST GET /rate_limit while it has nothing observed.
        // Fire-and-forget and self-throttled, so it costs the sync neither latency nor quota (GitHub
        // documents that endpoint as not counting against the limit) — see GitHubRestRateLimitSeeder.
        rateLimitSeeder.seedIfUnobserved(scopeId, token);
        var client = clientFactory.withBearerTokenAndAttribute(
                baseClient, token, GitHubCredentialRefusalFilter.SCOPE_ID_ATTRIBUTE, scopeId);
        Long installationId = access.source().installationId();
        return installationId != null
                ? clientFactory.withAttribute(client, ProviderGraphQlThrottle.INSTALLATION_ATTRIBUTE, installationId)
                : client;
    }

    /** As {@link #forScope(Long)}, for a caller that writes: a mutation asks {@code guard} first and is sent once. */
    public HttpGraphQlClient forWrites(Long scopeId, ProviderWriteGuard guard) {
        return clientFactory.withWriteGuard(forScope(scopeId), guard);
    }

    /** The request attribute that names a {@link ProviderReply.Exchange} for the response's status and headers. */
    public static final String EXCHANGE_ATTRIBUTE = GitHubGraphQlClientProvider.class.getName() + ".exchange";

    /** Uses the same credential snapshot that admitted the commit identity read. */
    public HttpGraphQlClient forCredential(long scopeId, SourceAccess credential, ProviderReply.Exchange exchange) {
        var client = clientFactory.withBearerTokenAndAttribute(
                baseClient, tokenOf(credential), GitHubCredentialRefusalFilter.SCOPE_ID_ATTRIBUTE, scopeId);
        return clientFactory.withAttribute(client, EXCHANGE_ATTRIBUTE, exchange);
    }

    /** A restore read must not record a credential refusal. */
    public HttpGraphQlClient forRestoreRead(SourceAccess credential) {
        return withToken(tokenOf(credential));
    }

    /**
     * Returns an authenticated HttpGraphQlClient using the provided token.
     * <p>
     * Use this method when you already have a valid token (e.g., from a webhook
     * context
     * or cached installation token).
     *
     * @param token the OAuth/installation token
     * @return authenticated HttpGraphQlClient
     */
    public HttpGraphQlClient withToken(String token) {
        return clientFactory.withBearerToken(baseClient, token);
    }

    /**
     * Extracts rate limit data from the {@code rateLimit} field of a GraphQL response and updates the
     * tracker for the given scope. Call after every GraphQL query execution.
     *
     * @return the extracted rate limit info, or null if not present
     */
    @Nullable
    public GHRateLimit trackRateLimit(Long scopeId, @Nullable ClientGraphQlResponse response) {
        return rateLimitTracker.updateFromResponse(scopeId, response);
    }

    public RateLimitTracker getRateLimitTracker() {
        return rateLimitTracker;
    }

    /**
     * Call before making GraphQL requests in a loop to proactively avoid hitting the rate limit.
     *
     * @return true if the method waited, false if no waiting was needed
     * @throws InterruptedException if the thread is interrupted while waiting
     */
    public boolean waitIfRateLimitLow(Long scopeId) throws InterruptedException {
        return rateLimitTracker.waitIfNeeded(scopeId);
    }

    /** Use to decide whether to abort a sync operation early. */
    public boolean isRateLimitCritical(Long scopeId) {
        return rateLimitTracker.isCritical(scopeId);
    }

    public int getRateLimitRemaining(Long scopeId) {
        return rateLimitTracker.getRemaining(scopeId);
    }

    /** @return the reset instant, or null if unknown */
    public @Nullable Instant getRateLimitResetAt(Long scopeId) {
        return rateLimitTracker.getResetAt(scopeId);
    }

    public String getToken(Long scopeId) {
        return tokenOf(access(scopeId));
    }

    private SourceAccess access(Long scopeId) {
        // Fail fast for suspended/inactive scopes - don't waste API calls
        return credentials
                .withToken(scopeId)
                .orElseThrow(() -> new IllegalStateException(
                        "Scope " + scopeId + " is not active or has no active GitHub connection."));
    }

    private String tokenOf(SourceAccess access) {
        var source = access.source();
        if (source.kind() != IntegrationKind.GITHUB) throw new IllegalStateException("Expected a GitHub connection");
        if (source.authMode() == AuthMode.INSTALLATION_APP) {
            Long installationId = source.installationId();
            if (installationId == null) {
                throw new IllegalStateException("Connection " + source.connectionId() + " has no installation ID.");
            }
            return installationTokens.installationToken(installationId);
        }
        if (access.bearer() == null || access.bearer().token().isBlank()) {
            throw new IllegalStateException(
                    "Connection " + source.connectionId() + " uses a personal access token but none is stored.");
        }
        return access.bearer().token();
    }
}
