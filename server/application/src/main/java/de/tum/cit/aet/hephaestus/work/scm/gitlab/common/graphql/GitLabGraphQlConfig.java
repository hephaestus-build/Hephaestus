package de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql;

import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.HEADER_RATE_LIMIT_LIMIT;
import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.HEADER_RATE_LIMIT_REMAINING;
import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.HEADER_RATE_LIMIT_RESET;
import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.JITTER_FACTOR;
import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.TRANSPORT_INITIAL_BACKOFF;
import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.TRANSPORT_MAX_BACKOFF;
import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.TRANSPORT_MAX_RETRIES;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.work.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.work.scm.common.MutationGuardInterceptor;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlThrottle;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmTransportErrors;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabRateLimitTracker;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.metrics.GitLabMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.Serial;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;
import reactor.util.retry.Retry;
import tools.jackson.databind.json.JsonMapper;

/**
 * Configuration for GitLab GraphQL API client.
 * <p>
 * Only loaded when {@code hephaestus.integration.gitlab.enabled=true}. Creates a base
 * {@link WebClient} and {@link HttpGraphQlClient} for GitLab API access.
 * No hardcoded base URL — URLs are per-workspace (self-hosted support).
 */
@Configuration
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabGraphQlConfig {

    private final ProviderGraphQlThrottle throttle;

    private static final Logger log = LoggerFactory.getLogger(GitLabGraphQlConfig.class);

    private static final int MAX_BUFFER_SIZE = 16 * 1024 * 1024; // 16MB

    // Retry configuration for GitLab 5xx errors
    private static final int MAX_RETRIES = 5;
    private static final Duration INITIAL_BACKOFF = Duration.ofSeconds(5);
    private static final Duration MAX_BACKOFF = Duration.ofSeconds(60);

    private final GitLabRateLimitTracker rateLimitTracker;

    private final ScmServerEndpointPolicy endpoints;

    public GitLabGraphQlConfig(
            @Lazy GitLabRateLimitTracker rateLimitTracker,
            ScmServerEndpointPolicy endpoints,
            Clock clock,
            MeterRegistry meters) {
        this.throttle = new ProviderGraphQlThrottle(
                clock, meters.counter(GitLabMetrics.GITLAB_SYNC_ERRORS_TOTAL, "category", "rate_limited")::increment);
        this.rateLimitTracker = rateLimitTracker;
        this.endpoints = endpoints;
    }

    @Bean
    @Qualifier("gitLabGraphQlWebClient")
    public WebClient gitLabGraphQlWebClient(JsonMapper baseObjectMapper, WebClient.Builder webClients) {
        // Set the buffer limit on the custom decoder too — defaultCodecs().maxInMemorySize()
        // does not apply to custom-registered codecs, so large responses would otherwise hit
        // the 256 KB default. Mirrors GitHubGraphQlConfig.
        JacksonJsonDecoder graphQlJsonDecoder = new JacksonJsonDecoder(baseObjectMapper);
        graphQlJsonDecoder.setMaxInMemorySize(MAX_BUFFER_SIZE);

        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(config -> {
                    config.defaultCodecs().maxInMemorySize(MAX_BUFFER_SIZE);
                    config.customCodecs().register(new JacksonJsonEncoder(baseObjectMapper));
                    config.customCodecs().register(graphQlJsonDecoder);
                })
                .build();

        // GitLab rate limit is 100 points/min — 10 connections is generous
        // Use LIFO to prefer fresh connections, mitigating PrematureCloseException
        // from stale keep-alive connections (matches GitHub config)
        ConnectionProvider connectionProvider = ConnectionProvider.builder("gitlab-graphql")
                .maxConnections(10)
                .maxIdleTime(Duration.ofSeconds(20))
                .maxLifeTime(Duration.ofMinutes(3))
                .pendingAcquireTimeout(Duration.ofSeconds(60))
                .evictInBackground(Duration.ofSeconds(60))
                .lifo()
                .build();

        // 75s response timeout covers the extended GraphQL timeout (60s) with margin
        HttpClient httpClient = HttpClient.create(connectionProvider)
                .resolver(endpoints.resolverGroup())
                .responseTimeout(Duration.ofSeconds(75));

        return webClients
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .exchangeStrategies(strategies)
                .filter(throttle.capture(GitLabGraphQlClientProvider.EXCHANGE_ATTRIBUTE))
                .filter(rateLimitTrackingFilter())
                .filter(MutationGuardInterceptor.readsOnly(retryFilter()))
                .filter(MutationGuardInterceptor.readsOnly(transportErrorRetryFilter()))
                .build();
    }

    @Bean
    @Qualifier("gitLabGraphQlClient")
    public HttpGraphQlClient gitLabGraphQlClient(
            @Qualifier("gitLabGraphQlWebClient") WebClient webClient, ProviderGraphQlClientFactory clientFactory) {
        // Operations are loaded from graphql/gitlab/operations/ by name.
        // Shared fragments from graphql/gitlab/fragments/GitLabUserFields.graphql are
        // selectively appended by FragmentMergingDocumentSource: only fragments that are
        // actually referenced (transitively via ...FragmentName spreads) are included.
        Resource fragmentFile = new ClassPathResource("graphql/gitlab/fragments/GitLabUserFields.graphql");
        FragmentMergingDocumentSource documentSource = new FragmentMergingDocumentSource(
                List.of(
                        new ClassPathResource("graphql/gitlab/operations/"),
                        new ClassPathResource("graphql/gitlab/fragments/")),
                List.of(".graphql", ".gql"),
                List.of(fragmentFile));
        return clientFactory.create(webClient, documentSource, throttle);
    }

    /**
     * Exchange filter that logs rate limit info AND updates the per-scope rate limit tracker.
     * <p>
     * Uses the {@code (request, next)} filter pattern (not just response processor) to access
     * the scopeId from the request's {@link GitLabWebClients#SCOPE_ID_ATTRIBUTE}.
     * The tracker update is a non-blocking side-effect via {@code doOnNext}.
     * <p>
     * Package-private for direct unit testing of the scopeId-attribute → tracker seam
     * (see {@code GitLabGraphQlConfigRateLimitFilterTest}) without a full WebClient round-trip.
     */
    ExchangeFilterFunction rateLimitTrackingFilter() {
        return (request, next) -> next.exchange(request).doOnNext(response -> {
            logRateLimitInfo(response);

            request.attribute(GitLabGraphQlClientProvider.EXCHANGE_ATTRIBUTE)
                    .filter(ProviderReply.Exchange.class::isInstance)
                    .map(ProviderReply.Exchange.class::cast)
                    .ifPresent(exchange -> exchange.record(
                            response.statusCode().value(),
                            ProviderReply.headersOf(response.headers().asHttpHeaders())));
            // Update per-scope rate limit tracker from response headers
            request.attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE)
                    .ifPresent(scopeIdObj -> rateLimitTracker.updateFromHeaders(
                            (Long) scopeIdObj,
                            Objects.requireNonNull(response).headers().asHttpHeaders()));
        });
    }

    private void logRateLimitInfo(ClientResponse response) {
        HttpHeaders headers = Objects.requireNonNull(response).headers().asHttpHeaders();

        String remaining = headers.getFirst(HEADER_RATE_LIMIT_REMAINING);
        String limit = headers.getFirst(HEADER_RATE_LIMIT_LIMIT);
        String reset = headers.getFirst(HEADER_RATE_LIMIT_RESET);

        if (remaining != null && limit != null) {
            try {
                int remainingInt = Integer.parseInt(remaining);
                int limitInt = Integer.parseInt(limit);
                double usagePercent = limitInt > 0 ? (100.0 * (limitInt - remainingInt)) / limitInt : 0;

                if (usagePercent > 80) {
                    log.warn(
                            "Approaching GitLab GraphQL rate limit: remaining={}, limit={}, usagePercent={}, resetEpoch={}",
                            remaining,
                            limit,
                            String.format("%.1f", usagePercent),
                            reset);
                }
            } catch (NumberFormatException e) {
                log.debug("Could not parse GitLab rate limit headers: remaining={}, limit={}", remaining, limit);
            }
        }

        if (Objects.requireNonNull(response).statusCode().value() == 429) {
            log.warn("Exceeded GitLab rate limit: status=429, resetEpoch={}", reset);
        }
    }

    /** Pass throttles through so the provider deadline reaches the read that asked. */
    ExchangeFilterFunction retryFilter() {
        return (request, next) -> next.exchange(request)
                .flatMap(response -> {
                    HttpStatusCode status = Objects.requireNonNull(response).statusCode();

                    if (status.is5xxServerError()) {
                        return Objects.requireNonNull(response)
                                .releaseBody()
                                .then(Mono.error(new RetryableStatusException(status.value())));
                    }

                    return Mono.just(response);
                })
                .retryWhen(Retry.backoff(MAX_RETRIES, INITIAL_BACKOFF)
                        .maxBackoff(MAX_BACKOFF)
                        .jitter(JITTER_FACTOR)
                        .filter(throwable -> throwable instanceof RetryableStatusException)
                        .doBeforeRetry(signal -> {
                            var ex = (RetryableStatusException) signal.failure();
                            log.warn(
                                    "Retrying GitLab GraphQL request: statusCode={}, attempt={}, maxRetries={}",
                                    ex.getStatusCode(),
                                    signal.totalRetries() + 1,
                                    MAX_RETRIES);
                        })
                        .onRetryExhaustedThrow((spec, signal) -> {
                            var ex = (RetryableStatusException) signal.failure();
                            log.warn(
                                    "Failed GitLab GraphQL request after retries exhausted: retryCount={}, statusCode={}",
                                    MAX_RETRIES,
                                    ex.getStatusCode());
                            return new GitLabGraphQlRetryExhaustedException(
                                    "GitLab GraphQL request failed after " + MAX_RETRIES
                                            + " retries (status="
                                            + ex.getStatusCode()
                                            + ")",
                                    ex);
                        }));
    }

    private ExchangeFilterFunction transportErrorRetryFilter() {
        return (request, next) -> next.exchange(request)
                .retryWhen(Retry.backoff(TRANSPORT_MAX_RETRIES, TRANSPORT_INITIAL_BACKOFF)
                        .maxBackoff(TRANSPORT_MAX_BACKOFF)
                        .jitter(JITTER_FACTOR)
                        .filter(ScmTransportErrors::isTransportError)
                        .doBeforeRetry(signal -> {
                            Throwable failure = signal.failure();
                            log.warn(
                                    "Retrying GitLab GraphQL request after transport error: errorType={}, attempt={}",
                                    failure.getClass().getSimpleName(),
                                    signal.totalRetries() + 1);
                        })
                        .onRetryExhaustedThrow((spec, signal) -> {
                            Throwable failure = signal.failure();
                            log.warn(
                                    "Failed GitLab GraphQL request after transport retries exhausted: retryCount={}, errorType={}",
                                    signal.totalRetries(),
                                    failure.getClass().getSimpleName());
                            return new GitLabTransportRetryExhaustedException(
                                    "GitLab GraphQL request failed after transport retries: " + failure.getMessage(),
                                    failure);
                        }));
    }

    /**
     * Internal exception for retryable server errors (5xx).
     */
    private static class RetryableStatusException extends RuntimeException {

        @Serial
        private static final long serialVersionUID = 1L;

        private final int statusCode;

        RetryableStatusException(int statusCode) {
            super("Retryable HTTP error: " + statusCode);
            this.statusCode = statusCode;
        }

        int getStatusCode() {
            return statusCode;
        }
    }

    /**
     * Thrown when GitLab GraphQL requests fail after exhausting HTTP-level retries.
     */
    private static class GitLabGraphQlRetryExhaustedException extends RuntimeException implements TransientFailure {

        @Serial
        private static final long serialVersionUID = 1L;

        GitLabGraphQlRetryExhaustedException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Thrown when GitLab GraphQL requests fail after exhausting transport-level retries.
     */
    private static class GitLabTransportRetryExhaustedException extends RuntimeException implements TransientFailure {

        @Serial
        private static final long serialVersionUID = 1L;

        GitLabTransportRetryExhaustedException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
