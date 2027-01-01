package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.metrics.GitHubMetrics;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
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
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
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
         * A repeat of the page can pass now: another transaction was in the way of the write, or GitHub answered with a
         * passing error in place of data.
         */
        RETRYABLE,

        /**
         * GitHub gave no answer, also after the repeats of the client. The page is not read again now, because each
         * repeat here would repeat all of those. The next run reads it.
         * Includes: timeouts, network errors, 500, 502, 503, 504.
         */
        UNAVAILABLE,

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

    private final Map<Category, Counter> counters = new EnumMap<>(Category.class);

    public GitHubExceptionClassifier(MeterRegistry meterRegistry) {
        for (Category category : Category.values()) {
            // The client counts each limit when GitHub sends it.
            if (category == Category.RATE_LIMITED) continue;
            counters.put(
                    category,
                    Counter.builder(GitHubMetrics.GITHUB_SYNC_ERRORS_TOTAL)
                            .description("GitHub sync operations that failed on the last attempt, by category")
                            .tag("category", category.name().toLowerCase(Locale.ROOT))
                            .register(meterRegistry));
        }
    }

    /**
     * Classifies an exception and returns the category.
     *
     * @param e the exception to classify
     * @return the error category
     */
    public Category classify(@Nullable Throwable e) {
        return classifyWithDetails(e).category();
    }

    /**
     * Classifies an exception with full details including rate limit reset time.
     *
     * @param e the exception to classify
     * @return classification result with category and additional details
     */
    public ClassificationResult classifyWithDetails(@Nullable Throwable e) {
        ClassificationResult result = doClassify(e);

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

        // An installation without a token, suspended or not, is an auth error, however deeply it is wrapped
        InstallationRefusedException refused = refusedInstallation(e);
        if (refused != null) {
            return ClassificationResult.of(
                    Category.AUTH_ERROR,
                    "Installation " + refused.getInstallationId() + " gets no token: " + type(refused));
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
        if (e instanceof UnexpectedRollbackException || cause instanceof UnexpectedRollbackException) {
            return ClassificationResult.of(
                    Category.RETRYABLE, "Transaction rollback detected - will retry: " + type(cause));
        }

        // Check for WebClient response exceptions (HTTP errors)
        var throttle = ProviderReply.causeOf(e, ProviderReply.ThrottleException.class);
        if (throttle != null) {
            return ClassificationResult.rateLimited(throttle.until(), "Provider rate limit");
        }
        var refusal = ProviderReply.refusalOf(e);
        if (refusal != null) {
            var result = classifyReply(ProviderReply.signalOf(refusal));
            return result.category() == Category.RETRYABLE
                    ? ClassificationResult.of(Category.UNAVAILABLE, result.message())
                    : result;
        }

        // Check for WebClient request exceptions (network errors before response)
        if (cause instanceof WebClientRequestException) {
            return classifyNetworkException(cause.getCause() != null ? cause.getCause() : cause);
        }

        // Check for timeout exceptions
        if (isTimeoutException(cause)) {
            return ClassificationResult.of(Category.UNAVAILABLE, "Timeout: " + type(cause));
        }

        // Check for network/IO exceptions
        if (isNetworkException(cause)) {
            return classifyNetworkException(cause);
        }

        // A failed request for a token wraps its outage once more than a failed read.
        var broken = ProviderReply.causeOf(e, IOException.class);
        if (broken != null) {
            return ClassificationResult.of(Category.UNAVAILABLE, "IO error: " + type(broken));
        }
        var late = ProviderReply.causeOf(e, TimeoutException.class);
        if (late != null) {
            return ClassificationResult.of(Category.UNAVAILABLE, "Timeout: " + type(late));
        }

        var fieldFailure = ProviderReply.causeOf(e, FieldAccessException.class);
        if (fieldFailure != null) return classifyReply(ProviderReply.signalOf(fieldFailure));

        return ClassificationResult.of(Category.UNKNOWN, "Unclassified: " + type(cause));
    }

    private ClassificationResult classifyNetworkException(Throwable e) {
        return ClassificationResult.of(Category.UNAVAILABLE, "Network error: " + type(e));
    }

    /**
     * The summary is logged by every sync service, so it names a failure by its HTTP status, GraphQL error type or
     * exception class only. Provider, client and driver texts quote request URIs, private repository and user
     * names and rejected row values. Classification summaries and diagnostics exclude those texts.
     */
    private static String type(Throwable e) {
        return e.getClass().getSimpleName();
    }

    /** A failed page can be skipped. A lost job, ended connection or unusable installation stops the entire run. */
    public static void rethrowIfStopped(Throwable failure) {
        var lost = ProviderReply.causeOf(failure, SyncRunLostException.class);
        if (lost != null) throw lost;
        var ended = ProviderReply.causeOf(failure, ConnectionEndedException.class);
        if (ended != null) throw ended;
        var missing = ProviderReply.causeOf(failure, InstallationNotFoundException.class);
        if (missing != null) throw missing;
        var refused = refusedInstallation(failure);
        if (refused != null) throw refused;
    }

    private static @Nullable InstallationRefusedException refusedInstallation(Throwable e) {
        // Each throwable is visited once, so a cyclic cause chain still ends.
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = e; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof InstallationRefusedException refused) {
                return refused;
            }
        }
        return ProviderReply.causeOf(e, InstallationRefusedException.class);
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

    /** For a catch that ends the operation. Retry decisions use {@link #classifyWithDetails} instead. */
    public ClassificationResult recordFailure(Throwable failure) {
        var result = classifyWithDetails(failure);
        recordFailure(result.category());
        return result;
    }

    /** Call once when the operation stops, after the last attempt. The client counts rate limits. */
    public void recordFailure(Category category) {
        Counter counter = counters.get(category);
        if (counter != null) counter.increment();
    }
}
