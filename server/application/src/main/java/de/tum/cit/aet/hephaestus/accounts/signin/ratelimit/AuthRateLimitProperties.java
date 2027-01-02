package de.tum.cit.aet.hephaestus.accounts.signin.ratelimit;

import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketLimit;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.validation.annotation.Validated;

/**
 * Rate-limit knobs for sensitive and resource-intensive endpoints, bound to {@code hephaestus.auth.rate-limit.*}.
 *
 * <p>Each limit is a token bucket of {@code capacity} tokens that refills the full capacity once
 * per {@code period} (interval refill — a fresh budget every window, not a trickle). {@code application.yml}
 * holds every value and its environment variable. This record holds no defaults: startup refuses a missing value and
 * names each one, so a deleted line cannot loosen a limit.
 *
 * <p>Each component sizes the {@link de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit} of the same name, which says
 * whose budget a request spends. The operations that spend it declare it with
 * {@link de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited}. Passkey sign-in takes the size of {@code openRequest}.
 * Passkey management and confirmation take the size of {@code oauthAuthorization}.
 *
 * <p>Set {@code enabled=false} to bypass the filter entirely (e.g. load tests). The limits are
 * shared across replicas through the PostgreSQL store in {@link AuthRateLimitConfig}.
 *
 * <p>Proxy trust is owned by the servlet container via {@code server.forward-headers-strategy: native}
 * (prod), which rewrites {@code getRemoteAddr()} to the real client before the filter runs; the filter
 * keys IP buckets purely off {@code getRemoteAddr()}. Configure proxy topology via
 * {@code server.tomcat.remoteip.*}, not here.
 *
 * @param enabled Turns on rate limits for sign-in, session and other sensitive endpoints. Turn it off only for load
 *     tests.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.auth.rate-limit")
public record AuthRateLimitProperties(
        // A Boolean, not a boolean: an absent key would read as false and turn every limit off without a word.
        @NotNull Boolean enabled,
        // Spring's metadata processor needs this marker on each external record to list capacity and period.
        @NestedConfigurationProperty @Valid @NotNull BucketLimit oauthAuthorization,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit refresh,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit clientSession,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit deleteUser,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit export,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit conversationTurns,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit reviewRequest,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit syncTrigger,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit gitlabTokenValidation,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit mcpCall,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit publicUsage,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit browserReports,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit hostPairing,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit hostCodeEntry,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit hostSession,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit hostSubmission,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit hostReviewRead,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit openRequest,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit workRead,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit providerCall,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit modelCheck,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit startWork,
        @NestedConfigurationProperty @Valid @NotNull BucketLimit fileExport) {}
