package de.tum.cit.aet.hephaestus.work.scm.github.common;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.work.scm.github.metrics.GitHubMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.FieldAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.web.reactive.function.client.WebClientRequestException;

/** Classifies GitHub API failures for retry decisions. A not-found response does not prove deletion. */
@Component
@Slf4j
public class GitHubExceptionClassifier {

    public enum Category {
        /**
         * Transient failures that should be retried with exponential backoff.
         * Includes: timeouts, network errors, 500, 502, 503, 504.
         */
        RETRYABLE,

        /**
         * Rate limit exceeded - wait for reset time, then retry.
         * Includes: 429 Too Many Requests, 403 with rate limit headers.
         */
        RATE_LIMITED,

        /**
         * Resource not found or not accessible.
         * Includes: 404 Not Found, GraphQL NOT_FOUND errors.
         */
        NOT_FOUND,

        /**
         * GitHub refuses the credential itself - sync should be aborted. Says nothing about a repository.
         * Includes: 401 Unauthorized, GraphQL UNAUTHENTICATED, a suspended installation.
         */
        AUTH_ERROR,

        /**
         * GitHub accepts the credential and refuses this one read. Says nothing about the credential.
         * Includes: 403 Forbidden (non-rate-limit), GraphQL FORBIDDEN and UNAUTHORIZED.
         */
        FORBIDDEN,

        /**
         * Client error - bad request that won't succeed on retry.
         * Includes: 400 Bad Request, 422 Unprocessable Entity.
         */
        CLIENT_ERROR,

        /**
         * Unclassified exception - requires investigation.
         */
        UNKNOWN,
    }

    /**
     * Result of exception classification including optional rate limit reset time.
     */
    public record ClassificationResult(
            Category category,
            @Nullable Instant rateLimitResetAt,
            @Nullable Duration suggestedWait,
            String message) {
        public static ClassificationResult of(Category category, String message) {
            return new ClassificationResult(category, null, null, message);
        }

        public static ClassificationResult rateLimited(Instant resetAt, String message) {
            Duration wait = Duration.between(Instant.now(), resetAt);
            if (wait.isNegative()) {
                wait = Duration.ofSeconds(60); // Default wait if reset time is in the past
            }
            return new ClassificationResult(Category.RATE_LIMITED, resetAt, wait, message);
        }

        public static ClassificationResult rateLimited(Duration suggestedWait, String message) {
            return new ClassificationResult(
                    Category.RATE_LIMITED, Instant.now().plus(suggestedWait), suggestedWait, message);
        }
    }

    private final Counter retryableCounter;
    private final Counter rateLimitedCounter;
    private final Counter notFoundCounter;
    private final Counter authErrorCounter;
    private final Counter forbiddenCounter;
    private final Counter clientErrorCounter;
    private final Counter unknownCounter;

    public GitHubExceptionClassifier(MeterRegistry meterRegistry) {
        this.retryableCounter = Counter.builder(GitHubMetrics.GITHUB_SYNC_ERRORS_TOTAL)
                .description("Total GitHub sync errors by category")
                .tag("category", "retryable")
                .register(meterRegistry);

        this.rateLimitedCounter = Counter.builder(GitHubMetrics.GITHUB_SYNC_ERRORS_TOTAL)
                .description("Total GitHub sync errors by category")
                .tag("category", "rate_limited")
                .register(meterRegistry);

        this.notFoundCounter = Counter.builder(GitHubMetrics.GITHUB_SYNC_ERRORS_TOTAL)
                .description("Total GitHub sync errors by category")
                .tag("category", "not_found")
                .register(meterRegistry);

        this.authErrorCounter = Counter.builder(GitHubMetrics.GITHUB_SYNC_ERRORS_TOTAL)
                .description("Total GitHub sync errors by category")
                .tag("category", "auth_error")
                .register(meterRegistry);

        this.forbiddenCounter = Counter.builder(GitHubMetrics.GITHUB_SYNC_ERRORS_TOTAL)
                .description("Total GitHub sync errors by category")
                .tag("category", "forbidden")
                .register(meterRegistry);

        this.clientErrorCounter = Counter.builder(GitHubMetrics.GITHUB_SYNC_ERRORS_TOTAL)
                .description("Total GitHub sync errors by category")
                .tag("category", "client_error")
                .register(meterRegistry);

        this.unknownCounter = Counter.builder(GitHubMetrics.GITHUB_SYNC_ERRORS_TOTAL)
                .description("Total GitHub sync errors by category")
                .tag("category", "unknown")
                .register(meterRegistry);
    }

    /**
     * Classifies an exception and returns the category.
     * Also increments the appropriate metrics counter.
     *
     * @param e the exception to classify
     * @return the error category
     */
    public Category classify(@Nullable Throwable e) {
        return classifyWithDetails(e).category();
    }

    /**
     * Classifies an exception with full details including rate limit reset time.
     * Also increments the appropriate metrics counter.
     *
     * @param e the exception to classify
     * @return classification result with category and additional details
     */
    public ClassificationResult classifyWithDetails(@Nullable Throwable e) {
        ClassificationResult result = doClassify(e);
        incrementCounter(result.category());

        if (log.isDebugEnabled()) {
            log.debug(
                    "Classified exception: category={}, type={}, message={}",
                    result.category(),
                    e != null ? e.getClass().getSimpleName() : "null",
                    result.message());
        }

        return result;
    }

    /**
     * Checks if an exception is retryable (either RETRYABLE or RATE_LIMITED).
     *
     * @param e the exception to check
     * @return true if the operation should be retried
     */
    public boolean isRetryable(Throwable e) {
        Category category = classify(e);
        return category == Category.RETRYABLE || category == Category.RATE_LIMITED;
    }

    /**
     * Classifies a GraphQL response for error handling.
     * Checks for NOT_FOUND errors in the response errors.
     *
     * @param response the GraphQL response to check
     * @return classification result, or null if no errors
     */
    @Nullable
    public ClassificationResult classifyGraphQlResponse(@Nullable ClientGraphQlResponse response) {
        if (response == null || response.getErrors().isEmpty()) return null;
        var signal = ProviderReply.graphQlSignal(response, null, error -> false);
        var result = classifyReply(signal);
        if (result.category() == Category.UNKNOWN) {
            log.warn(
                    "Unclassified GitHub GraphQL error: errors={}",
                    response.getErrors().size());
        }
        incrementCounter(result.category());
        return result;
    }

    private static ClassificationResult classifyReply(ProviderReply.Signal signal) {
        ProviderReply reply = ProviderReply.classify(signal, Instant.now());
        String summary = signal.summary(reply);
        return switch (reply) {
            case ProviderReply.Throttled throttle -> ClassificationResult.rateLimited(throttle.until(), summary);
            case ProviderReply.NotFound ignored -> ClassificationResult.of(Category.NOT_FOUND, summary);
            case ProviderReply.AuthLost ignored -> ClassificationResult.of(Category.AUTH_ERROR, summary);
            case ProviderReply.Forbidden ignored -> ClassificationResult.of(Category.FORBIDDEN, summary);
            case ProviderReply.Failed failed ->
                ClassificationResult.of(
                        switch (failed.kind()) {
                            case SERVER, TIMEOUT -> Category.RETRYABLE;
                            case CLIENT, RESOURCE_LIMIT -> Category.CLIENT_ERROR;
                            case UNKNOWN -> Category.UNKNOWN;
                        },
                        summary);
            case ProviderReply.Ok ignored -> ClassificationResult.of(Category.UNKNOWN, summary);
        };
    }

    private ClassificationResult doClassify(@Nullable Throwable e) {
        if (e == null) {
            return ClassificationResult.of(Category.UNKNOWN, "Null exception");
        }

        // Suspended installation - this is an auth error, not retryable, however deeply it is wrapped
        InstallationSuspendedException suspended = suspendedInstallation(e);
        if (suspended != null) {
            return ClassificationResult.of(
                    Category.AUTH_ERROR, "Installation " + suspended.getInstallationId() + " is suspended");
        }

        // Unwrap common wrapper exceptions
        Throwable cause = e;
        if (e.getCause() != null
                && (e instanceof RuntimeException
                        || e.getClass().getName().contains("CompletionException")
                        || e.getClass().getName().contains("ExecutionException"))) {
            cause = e.getCause();
        }

        // Inspect the original chain: unwrapping can discard Spring's translated concurrency type.
        if (isConcurrentWrite(e)) {
            return ClassificationResult.of(
                    Category.RETRYABLE, "Concurrent database write - will retry: " + type(cause));
        }

        // UnexpectedRollbackException is transient — typically caused by a nested
        // transaction that was rolled back (e.g., deadlock in a sub-transaction)
        if (cause instanceof UnexpectedRollbackException) {
            return ClassificationResult.of(
                    Category.RETRYABLE, "Transaction rollback detected - will retry: " + type(cause));
        }

        // Check for WebClient response exceptions (HTTP errors)
        var throttle = ProviderReply.causeOf(e, ProviderReply.ThrottleException.class);
        if (throttle != null) {
            return ClassificationResult.rateLimited(throttle.until(), "Provider rate limit");
        }
        var refusal = ProviderReply.refusalOf(e);
        if (refusal != null) return classifyReply(ProviderReply.signalOf(refusal));

        // Check for WebClient request exceptions (network errors before response)
        if (cause instanceof WebClientRequestException) {
            return classifyNetworkException(cause.getCause() != null ? cause.getCause() : cause);
        }

        // Check for timeout exceptions
        if (isTimeoutException(cause)) {
            return ClassificationResult.of(Category.RETRYABLE, "Timeout: " + type(cause));
        }

        // Check for network/IO exceptions
        if (isNetworkException(cause)) {
            return classifyNetworkException(cause);
        }

        // Check for IOException (may indicate network issues)
        if (cause instanceof IOException) {
            return ClassificationResult.of(Category.RETRYABLE, "IO error: " + type(cause));
        }

        var fieldFailure = ProviderReply.causeOf(e, FieldAccessException.class);
        if (fieldFailure != null) return classifyReply(ProviderReply.signalOf(fieldFailure));

        return ClassificationResult.of(Category.UNKNOWN, "Unclassified: " + type(cause));
    }

    private ClassificationResult classifyNetworkException(Throwable e) {
        return ClassificationResult.of(Category.RETRYABLE, "Network error: " + type(e));
    }

    /**
     * The summary is logged by every sync service, so it names a failure by its HTTP status, GraphQL error type or
     * exception class only. Provider, client and driver texts quote request URIs, private repository and user
     * names and rejected row values. Classification summaries and diagnostics exclude those texts.
     */
    private static String type(Throwable e) {
        return e.getClass().getSimpleName();
    }

    private static @Nullable InstallationSuspendedException suspendedInstallation(Throwable e) {
        // Each throwable is visited once, so a cyclic cause chain still ends.
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = e; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof InstallationSuspendedException suspended) {
                return suspended;
            }
        }
        return null;
    }

    /** Translated concurrency failures and driver deadlocks both require a fresh write transaction. */
    private boolean isConcurrentWrite(Throwable e) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof ConcurrencyFailureException) return true;
            String className = current.getClass().getName();
            String message = current.getMessage();

            // Spring/Hibernate deadlock exceptions
            if (className.contains("CannotAcquireLockException")
                    || className.contains("LockAcquisitionException")
                    || className.contains("DeadlockLoserDataAccessException")) {
                return true;
            }

            // PostgreSQL deadlock SQLState 40P01
            if (className.contains("SQLException") || className.contains("PSQLException")) {
                if (message != null && (message.contains("deadlock detected") || message.contains("40P01"))) {
                    return true;
                }
            }

            // Check message for deadlock indicators
            if (message != null && message.toLowerCase(Locale.ROOT).contains("deadlock")) {
                return true;
            }

            current = current.getCause();
        }
        return false;
    }

    private boolean isTimeoutException(Throwable e) {
        if (e instanceof TimeoutException || e instanceof SocketTimeoutException) {
            return true;
        }
        // Check for reactor/netty timeout exceptions
        String className = e.getClass().getName();
        return (className.contains("TimeoutException")
                || className.contains("ReadTimeoutException")
                || className.contains("WriteTimeoutException"));
    }

    /**
     * Checks if the exception indicates a network error.
     * <p>
     * Includes transport-level errors that occur during response streaming:
     * <ul>
     *   <li>PrematureCloseException: Connection closed mid-response (GitHub infra issues)</li>
     *   <li>Connection reset/abort errors</li>
     *   <li>Standard socket exceptions</li>
     * </ul>
     */
    private boolean isNetworkException(Throwable e) {
        if (e instanceof ConnectException || e instanceof SocketException || e instanceof UnknownHostException) {
            return true;
        }

        String className = e.getClass().getName();

        // Check for reactor-netty transport errors (PrematureCloseException, etc.)
        if (className.contains("PrematureCloseException")
                || className.contains("AbortedException")
                || className.contains("ConnectionException")
                || className.contains("ConnectionReset")) {
            return true;
        }

        // Check for Spring GraphQL transport exceptions
        return className.contains("GraphQlTransportException");
    }

    private void incrementCounter(Category category) {
        switch (category) {
            case RETRYABLE -> retryableCounter.increment();
            case RATE_LIMITED -> rateLimitedCounter.increment();
            case NOT_FOUND -> notFoundCounter.increment();
            case AUTH_ERROR -> authErrorCounter.increment();
            case FORBIDDEN -> forbiddenCounter.increment();
            case CLIENT_ERROR -> clientErrorCounter.increment();
            case UNKNOWN -> unknownCounter.increment();
        }
    }
}
